package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AvatarGroupEntry
import app.linkpoint.core.model.AvatarName
import app.linkpoint.core.model.DisplayNameValidationResult
import app.linkpoint.core.model.DisplayNameValidator
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.SetDisplayNameResult
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AsyncLoadState
import app.linkpoint.viewer.ui.components.LinkpointAsyncStateContainer
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingPlaceholder
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.loadAsyncOrError
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

private val cooldownDateFmt: DateTimeFormatter =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

/** Portrait slot being edited in [ProfileExtrasDialog]. */
enum class ProfilePortraitSlot {
    SECOND_LIFE,
    FIRST_LIFE,
}

data class PickerTextureEntry(
    val item: InventoryItem,
    val displayName: String,
    val assetId: UUID,
    val folderName: String,
)

/**
 * Selects the root folder to fetch for the profile texture picker:
 * - For My Inventory (`useLibrary == false`), selects the personal Textures folder
 *   (`typeDefault == 0 && !isLibraryFolder(id)`).
 * - For Library (`useLibrary == true`), selects a Library Textures folder if present,
 *   otherwise [InventoryState.libraryRootId] (or null when the grid has no Library).
 */
fun selectProfileTexturesRootFolderId(
    inventory: InventoryState,
    useLibrary: Boolean = false,
): UUID? {
    if (useLibrary) {
        val libraryRootId = inventory.libraryRootId ?: return null
        return inventory.folders.values.firstOrNull {
            it.typeDefault == InventoryActionLogic.ASSET_TEXTURE && inventory.isLibraryFolder(it.id)
        }?.id ?: libraryRootId
    }
    return inventory.personalSystemFolderId(InventoryActionLogic.ASSET_TEXTURE)
}

/**
 * Returns the unloaded non-Trash folder IDs inside the active profile textures root subtree
 * (My Inventory Textures or Library), ready to pass to [app.linkpoint.core.ViewerSession.fetchInventoryFolders].
 */
fun collectUnloadedProfileTextureFolderIds(
    inventory: InventoryState,
    useLibrary: Boolean = false,
): List<UUID> {
    val rootFolderId = selectProfileTexturesRootFolderId(inventory, useLibrary) ?: return emptyList()
    val trashId = inventory.trashFolderId()
    return inventory.subtreeFolderIds(rootFolderId).filter { folderId ->
        folderId !in inventory.loaded &&
            folderId != trashId &&
            !inventory.isFolderInTrash(folderId)
    }
}

/**
 * Pure, JVM-testable texture collector for [InventoryTexturePickerDialog]:
 * - Scopes results to My Inventory (`useLibrary == false`) or Library (`useLibrary == true`, when present).
 * - Excludes Trash folders, trashed items, and `AT_LINK` items pointing into Trash.
 * - Resolves `AT_LINK` targets through [InventoryState.resolveItem] and
 *   [BuildStudioTextureLogic.resolvePickerAssetId] (dropping unresolved or NIL targets).
 * - Searches and sorts by resolved target name (falling back to link name), description, or folder name.
 */
fun collectProfilePickerTextures(
    inventory: InventoryState,
    query: String = "",
    useLibrary: Boolean = false,
    locale: Locale = Locale.getDefault(),
): List<PickerTextureEntry> {
    val effectiveUseLibrary = useLibrary && inventory.libraryRootId != null
    val trashId = inventory.trashFolderId()
    val needle = query.trim().lowercase()
    return buildList {
        for ((folderId, items) in inventory.items) {
            if (folderId == trashId || inventory.isFolderInTrash(folderId)) continue
            if (inventory.isLibraryFolder(folderId) != effectiveUseLibrary) continue
            val folderName = inventory.folders[folderId]?.name.orEmpty()
            for (item in items) {
                if (inventory.isLibraryItem(item) != effectiveUseLibrary) continue
                if (inventory.isItemInTrash(item)) continue
                val resolved = inventory.resolveItem(item)
                if (inventory.isItemInTrash(resolved)) continue
                if (inventory.effectiveAssetTypeForResolved(resolved) != InventoryActionLogic.ASSET_TEXTURE) continue
                val assetId = BuildStudioTextureLogic.resolvePickerAssetId(inventory, item) ?: continue
                val displayName = BuildStudioTextureLogic.resolvePickerDisplayName(inventory, item)
                if (needle.isNotEmpty()) {
                    val displayDescription = resolved.description.ifBlank { item.description }
                    val matches = displayName.lowercase().contains(needle) ||
                        folderName.lowercase().contains(needle) ||
                        displayDescription.lowercase().contains(needle)
                    if (!matches) continue
                }
                add(
                    PickerTextureEntry(
                        item = item,
                        displayName = displayName,
                        assetId = assetId,
                        folderName = folderName,
                    ),
                )
            }
        }
    }.sortedWith(
        compareBy<PickerTextureEntry, String>(LocaleFormatters.stringComparator(locale = locale)) { it.displayName }
            .thenBy { it.item.id },
    )
}

/** Runs [collectProfilePickerTextures] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
suspend fun collectProfilePickerTexturesOffMainThread(
    inventory: InventoryState,
    query: String = "",
    useLibrary: Boolean = false,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    locale: Locale = Locale.getDefault(),
): List<PickerTextureEntry> = withContext(dispatcher) {
    collectProfilePickerTextures(
        inventory = inventory,
        query = query,
        useLibrary = useLibrary,
        locale = locale,
    )
}

/**
 * Modal Inventory Texture Picker for choosing a Second Life portrait or First Life photo
 * from the resident's inventory without typing raw asset UUIDs.
 */
@Composable
fun InventoryTexturePickerDialog(
    host: ViewerHost,
    slot: ProfilePortraitSlot,
    onSelectTexture: (UUID?) -> Unit,
    onDismiss: () -> Unit,
    titleOverride: String? = null,
    filterDispatcher: CoroutineDispatcher = Dispatchers.Default,
    onFetchFolders: suspend (List<UUID>) -> Unit = { folderIds -> host.session.fetchInventoryFolders(folderIds) },
    onFetchFolder: suspend (UUID, Boolean) -> Unit = { folderId, force ->
        host.session.fetchInventoryFolder(folderId, force = force)
    },
) {
    val title = titleOverride ?: stringResource(
        if (slot == ProfilePortraitSlot.SECOND_LIFE) {
            UiComponentsR.string.social_texture_picker_title_sl
        } else {
            UiComponentsR.string.social_texture_picker_title_fl
        },
    )
    if (rememberRlvaInventoryLocked(host)) {
        RlvaInventoryLockedModalDialog(
            host = host,
            title = title,
            testTag = "profile_texture_picker_rlva_locked",
            onDismiss = onDismiss,
        )
        return
    }
    val textureViewLocked = rememberRlvaTextureViewLocked(host)
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val inventory by host.session.inventory.collectAsStateWithLifecycle()
    val crawlProgress by host.session.inventoryCrawlProgress.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var useLibrary by remember { mutableStateOf(false) }
    val effectiveUseLibrary = useLibrary && inventory.libraryRootId != null
    val fetchState = rememberInventoryPickerFetchState(effectiveUseLibrary)
    var attemptedFolderIds by remember(effectiveUseLibrary) { mutableStateOf(emptySet<UUID>()) }

    val texturesRootFolderId = remember(inventory.folders, inventory.libraryRootId, effectiveUseLibrary) {
        selectProfileTexturesRootFolderId(inventory, useLibrary = effectiveUseLibrary)
    }

    LaunchedEffect(texturesRootFolderId, effectiveUseLibrary, inventory.folders, inventory.loaded, fetchState.retryNonce) {
        val isManualRetry = fetchState.consumeManualRefresh()
        if (texturesRootFolderId == null) {
            fetchState.clearError()
            return@LaunchedEffect
        }
        val rawUnloaded = collectUnloadedProfileTextureFolderIds(inventory, useLibrary = effectiveUseLibrary)
        val unloaded = if (isManualRetry) {
            rawUnloaded
        } else {
            rawUnloaded.filterNot { it in attemptedFolderIds }
        }
        if (unloaded.isNotEmpty()) {
            val succeeded = fetchState.runFetch(context = context, logTag = "InventoryTexturePicker") {
                onFetchFolders(unloaded)
            }
            if (succeeded) {
                attemptedFolderIds = attemptedFolderIds + unloaded
            }
        } else if (isManualRetry) {
            val _ = fetchState.runFetch(context = context, logTag = "InventoryTexturePicker") {
                onFetchFolder(texturesRootFolderId, true)
            }
        } else if (rawUnloaded.isEmpty()) {
            fetchState.clearError()
        }
    }

    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    var filteredTextures by remember { mutableStateOf<List<PickerTextureEntry>>(emptyList()) }
    var hasLoadedTextures by remember { mutableStateOf(false) }
    var lastAsyncQuery by remember { mutableStateOf(query) }
    val filterGeneration = remember { AtomicInteger(0) }
    LaunchedEffect(inventory, query, effectiveUseLibrary, activeLocaleTags, defaultLocale, filterDispatcher) {
        // Claim the generation up front so an older in-flight filter can
        // never publish after this effect has started.
        val generation = filterGeneration.incrementAndGet()
        val queryChanged = query != lastAsyncQuery
        lastAsyncQuery = query
        val debounceMs = InventoryActionLogic.queryCoalescingDelayMs(
            queryChanged = queryChanged,
            isCrawling = crawlProgress.isCrawling,
            hasPreviousResult = hasLoadedTextures,
        )
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        // Run the filter to completion even if this effect is restarted by
        // a fresh inventory emission while it is in flight: cancelling and
        // re-queueing on every emission can starve the first result
        // indefinitely under a busy inventory crawl (the same starvation
        // WardrobeLayerPickerSheet already guards against). The generation
        // guard keeps a superseded result from overwriting a newer one.
        val filtered = withContext(NonCancellable) {
            collectProfilePickerTexturesOffMainThread(
                inventory = inventory,
                query = query,
                useLibrary = effectiveUseLibrary,
                dispatcher = filterDispatcher,
                locale = defaultLocale,
            )
        }
        if (filterGeneration.get() == generation) {
            filteredTextures = filtered
            hasLoadedTextures = true
        }
    }

    // Read async filter state in the outer composition scope so this composable subscribes
    // before LaunchedEffect runs; otherwise ThemedDialog's initial subcomposition can miss
    // an async update that finishes before the dialog window first composes.
    val currentFilteredTextures = filteredTextures
    val currentHasLoadedTextures = hasLoadedTextures
    val currentLoadingFolder = fetchState.isLoading
    val currentFetchError = fetchState.errorMessage

    ThemedDialog(
        title = title,
        onDismissRequest = onDismiss,
        accentColor = cs.primary,
        maxWidth = 520.dp,
        maxHeight = 600.dp,
        scrollableBody = false,
        compactBodyHeaderReserve = 220.dp * currentEffectiveFontScale().coerceAtLeast(1f),
        modifier = Modifier.testTag("profile_texture_picker_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = { onSelectTexture(null) },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("profile_texture_picker_clear_btn"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_profile_portrait_clear", "Clear Portrait")))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_info_cancel", "Cancel")))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        ThemedSearchTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(stringResource(UiComponentsR.string.social_texture_picker_search_label)) },
            placeholder = { Text(stringResource(ViewerResourceBridge.stringResByName("social_texture_picker_search_placeholder", "Filter by texture name or folder…"))) },
            leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    ThemedIconButton(
                        onClick = { query = "" },
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(LinkpointIcons.Action.ClearInput, contentDescription = stringResource(ViewerResourceBridge.stringResByName("social_presence_and_logs_clear", "Clear")))
                    }
                }
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("profile_texture_picker_search"),
        )

        if (inventory.libraryRootId != null) {
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_texture_picker_scope_switcher"),
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedChip(
                    selected = !effectiveUseLibrary,
                    onClick = { useLibrary = false },
                    label = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_picker_root_my_inventory", "My Inventory"))) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_texture_picker_scope_personal"),
                )
                ThemedChip(
                    selected = effectiveUseLibrary,
                    onClick = { useLibrary = true },
                    label = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_tab_library", "Library"))) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_texture_picker_scope_library"),
                )
            }
        }

        InventoryPickerFetchErrorBanner(
            fetchState = fetchState,
            testTag = "profile_texture_picker_error_banner",
        )

        if (textureViewLocked) {
            ThemedInlineStatusBanner(
                message = stringResource(
                    ViewerResourceBridge.stringResByName(
                        "world_rlva_texture_view_locked_message",
                        "Texture previews are currently restricted by an active RLVa session.",
                    ),
                ),
                tone = StatusBadgeTone.WARNING,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_texture_picker_rlva_texture_locked_banner"),
            )
        }

        when {
            (currentLoadingFolder || !currentHasLoadedTextures) && currentFilteredTextures.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .compactChromeAdaptiveVerticalScroll(columnScope = this),
                ) {
                    SkeletonCardList(
                        modifier = Modifier.fillMaxWidth(),
                        contentDescription = stringResource(UiComponentsR.string.social_texture_picker_loading),
                    )
                }
            }

            currentFilteredTextures.isEmpty() && currentFetchError == null -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .compactChromeAdaptiveVerticalScroll(columnScope = this)
                        .padding(vertical = LocalLinkpointDensity.current.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("social_texture_picker_empty", "No textures found in loaded inventory folders.")),
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurfaceVariant,
                    )
                    if (texturesRootFolderId != null) {
                        ThemedButton(
                            onClick = { fetchState.retry() },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_texture_picker_load_btn"),
                        ) {
                            Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(stringResource(UiComponentsR.string.social_texture_picker_load_more))
                        }
                    }
                }
            }

            currentFilteredTextures.isNotEmpty() -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .adaptiveDialogListHeight(
                            columnScope = this,
                            unifiedScrollMaxHeight = 340.dp,
                        )
                        .testTag("profile_texture_picker_list"),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    items(currentFilteredTextures, key = { it.item.id }) { entry ->
                        ThemedSurface(
                            onClick = { onSelectTexture(entry.assetId) },
                            shape = LocalLinkpointLook.current.tileShape,
                            containerColor = contentCs.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 56.dp)
                                .semantics { role = Role.Button }
                                .testTag("profile_texture_picker_item_${entry.item.id}"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ProfileTexturePreview(
                                    host = host,
                                    textureId = entry.assetId,
                                    contentDescription = entry.displayName,
                                    isAvatarPortrait = false,
                                    previewSize = 44.dp,
                                    imageTestTag = "profile_texture_picker_thumbnail_image_${entry.item.id}",
                                    placeholderTestTag = "profile_texture_picker_thumbnail_placeholder_${entry.item.id}",
                                    modifier = Modifier.size(44.dp),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                ) {
                                    Text(
                                        text = entry.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (entry.folderName.isNotBlank()) {
                                        Text(
                                            text = entry.folderName,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = contentCs.onSurfaceVariant,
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
}

/**
 * Modal dialog for updating the resident's own Second Life display name via `SetDisplayName`.
 */
@Composable
fun EditDisplayNameDialog(
    host: ViewerHost,
    currentAvatarName: AvatarName?,
    onUpdated: (String) -> Unit,
    onDismiss: () -> Unit,
    submitDisplayName: suspend (String) -> SetDisplayNameResult = { name ->
        host.session.setDisplayName(name)
    },
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentDisplayName = currentAvatarName?.displayName
    var input by remember(currentDisplayName) {
        mutableStateOf(currentDisplayName.orEmpty())
    }
    var submitting by remember { mutableStateOf(false) }
    var resetting by remember { mutableStateOf(false) }
    var serverError by remember { mutableStateOf<String?>(null) }

    val validation = remember(input) { DisplayNameValidator.validate(input) }
    val codePoints = remember(input) {
        val trimmed = input.trim()
        trimmed.codePointCount(0, trimmed.length)
    }
    val validationError = when (val v = validation) {
        is DisplayNameValidationResult.Valid -> null

        is DisplayNameValidationResult.Invalid -> when (v.reason) {
            DisplayNameValidationResult.Reason.EMPTY -> stringResource(UiComponentsR.string.social_profile_display_name_empty_error)
            DisplayNameValidationResult.Reason.TOO_LONG -> stringResource(UiComponentsR.string.social_profile_display_name_too_long_error)
            DisplayNameValidationResult.Reason.INVALID_CHARACTERS -> stringResource(UiComponentsR.string.social_profile_display_name_invalid_chars_error)
        }
    }

    val config = LocalConfiguration.current
    val activeLocaleTags = config.locales.toLanguageTags()
    val activeLocale = config.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val currentNextUpdateMs = currentAvatarName?.nextUpdateMs
    val nextUpdateLabel = remember(currentNextUpdateMs, activeLocaleTags, activeLocale) {
        val ts = currentNextUpdateMs ?: return@remember null
        if (ts > System.currentTimeMillis()) {
            Instant.ofEpochMilli(ts)
                .atZone(ZoneId.systemDefault())
                .format(cooldownDateFmt.withLocale(activeLocale))
        } else {
            null
        }
    }

    val unavailableMsg = stringResource(UiComponentsR.string.social_profile_display_name_unavailable)
    val cooldownHint = stringResource(UiComponentsR.string.social_profile_display_name_cooldown_hint)
    val disconnectedMsg = stringResource(
        ViewerResourceBridge.stringResByName(
            "shell_reconnecting_action_unavailable",
            "Reconnecting to simulator. Please wait until connected.",
        ),
    )

    fun submit(candidate: String, isReset: Boolean) {
        scope.launch {
            submitting = true
            resetting = isReset
            serverError = null
            try {
                var result: SetDisplayNameResult? = null
                val dispatched = runConnectedSessionAction(
                    session = host.session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { serverError = it },
                    onFailure = { failure ->
                        serverError = failure.toUserFacingError(
                            context = context,
                            logTag = "EditDisplayName",
                        )
                    },
                ) {
                    result = submitDisplayName(candidate)
                }
                if (dispatched) {
                    when (val resolved = result) {
                        is SetDisplayNameResult.Accepted -> {
                            onUpdated(
                                resolved.avatarName.displayName.ifBlank {
                                    resolved.avatarName.legacyFullName
                                },
                            )
                        }

                        is SetDisplayNameResult.Cooldown -> {
                            serverError = resolved.reason.ifBlank { cooldownHint }
                        }

                        is SetDisplayNameResult.Rejected -> {
                            serverError = resolved.reason
                        }

                        SetDisplayNameResult.CapabilityUnavailable -> {
                            serverError = unavailableMsg
                        }

                        null -> Unit
                    }
                }
            } finally {
                submitting = false
                resetting = false
            }
        }
    }

    ThemedDialog(
        title = stringResource(UiComponentsR.string.social_profile_display_name_dialog_title),
        onDismissRequest = onDismiss,
        canDismiss = !submitting,
        accentColor = cs.primary,
        maxWidth = 460.dp,
        modifier = Modifier.testTag("profile_edit_display_name_dialog"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        ThemedTextField(
            value = input,
            onValueChange = {
                input = it
                serverError = null
            },
            label = { Text(stringResource(UiComponentsR.string.social_profile_display_name_input_label, codePoints)) },
            isError = validationError != null || serverError != null,
            errorMessage = serverError ?: validationError,
            supportingText = {
                val msg = serverError ?: validationError ?: cooldownHint
                Text(text = msg)
            },
            singleLine = true,
            enabled = !submitting,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("profile_display_name_input"),
        )

        if (nextUpdateLabel != null) {
            Text(
                text = stringResource(UiComponentsR.string.social_profile_display_name_cooldown_until, nextUpdateLabel),
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.tertiary,
                modifier = Modifier.linkpointPoliteStatus(),
            )
        }

        ThemedFlowActionRow(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
            verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        ) {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                enabled = !submitting,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_info_cancel", "Cancel")))
            }
            ThemedButton(
                onClick = { submit(candidate = "", isReset = true) },
                variant = ThemedButtonVariant.OUTLINED,
                enabled = !submitting && currentAvatarName?.isDisplayNameDefault != true,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("profile_display_name_reset_btn"),
            ) {
                Text(
                    stringResource(
                        if (resetting) {
                            UiComponentsR.string.social_profile_display_name_resetting
                        } else {
                            UiComponentsR.string.social_profile_display_name_reset
                        },
                    ),
                )
            }
            ThemedButton(
                onClick = { submit(candidate = input, isReset = false) },
                enabled = !submitting && validation is DisplayNameValidationResult.Valid,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("profile_display_name_save_btn"),
            ) {
                Text(
                    stringResource(
                        if (submitting && !resetting) {
                            UiComponentsR.string.social_profile_display_name_saving
                        } else {
                            UiComponentsR.string.social_profile_display_name_save
                        },
                    ),
                )
            }
        }
    }
}

/**
 * Modal inspector showing full group profile details loaded via `requestGroupProfileAsync`.
 */
@Composable
fun ProfileGroupInspectorDialog(
    host: ViewerHost,
    group: AvatarGroupEntry,
    onDismiss: () -> Unit,
    loadGroupProfile: suspend (UUID) -> GroupProfile? = { groupId ->
        host.session.requestGroupProfileAsync(groupId)
    },
) {
    val cs = MaterialTheme.colorScheme
    val loadingLabel = stringResource(UiComponentsR.string.social_profile_group_loading)
    val unavailableMsg = stringResource(UiComponentsR.string.social_profile_group_unavailable, group.groupName)
    var groupState by remember(group.groupId) {
        mutableStateOf<AsyncLoadState<GroupProfile>>(AsyncLoadState.Loading(loadingLabel))
    }
    var groupLoadAttempt by remember(group.groupId) { mutableIntStateOf(0) }

    LaunchedEffect(group.groupId, groupLoadAttempt) {
        groupState = AsyncLoadState.Loading(loadingLabel)
        groupState = loadAsyncOrError(
            errorMessage = unavailableMsg,
            fetch = { loadGroupProfile(group.groupId) },
        )
    }

    val loadedGroup = (groupState as? AsyncLoadState.Loaded)?.data

    ThemedDialog(
        title = loadedGroup?.name?.ifBlank { group.groupName } ?: group.groupName,
        onDismissRequest = onDismiss,
        accentColor = cs.primary,
        maxWidth = 480.dp,
        maxHeight = 520.dp,
        scrollableBody = false,
        modifier = Modifier.testTag("profile_group_inspector_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("profile_group_inspector_close_btn"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_info_close", "Close")))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(
                    columnScope = this,
                    enabled = groupState !is AsyncLoadState.Loaded,
                ),
        ) {
            LinkpointAsyncStateContainer(
                state = groupState,
                modifier = Modifier.fillMaxWidth(),
                loadingLabel = loadingLabel,
                loadingLayout = LinkpointLoadingLayout.Block,
                loadingPlaceholder = LinkpointLoadingPlaceholder.Detail,
                errorMessage = unavailableMsg,
                onRetry = { groupLoadAttempt++ },
                testTagPrefix = "profile_group_inspector",
            ) { gp ->
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ProfileTexturePreview(
                            host = host,
                            textureId = gp.insigniaId.takeUnless { it == Messages.NULL_UUID } ?: group.insigniaId,
                            contentDescription = gp.name,
                            isAvatarPortrait = false,
                            previewSize = 60.dp,
                            modifier = Modifier.size(60.dp),
                        )
                        val enrollment = stringResource(
                            if (gp.openEnrollment) {
                                UiComponentsR.string.social_profile_group_open_enrollment
                            } else {
                                UiComponentsR.string.social_profile_group_invite_only
                            },
                        )
                        val feeLabel = if (gp.membershipFee <= 0) {
                            stringResource(UiComponentsR.string.social_profile_group_free)
                        } else {
                            stringResource(UiComponentsR.string.social_profile_group_fee, gp.membershipFee)
                        }
                        val membersLabel = pluralStringResource(
                            ViewerResourceBridge.pluralResByName("social_profile_group_members", "%1\$d member", "%1\$d members"),
                            gp.memberCount,
                            gp.memberCount,
                        )
                        val rolesLabel = pluralStringResource(
                            UiComponentsR.plurals.social_profile_group_roles,
                            gp.roleCount,
                            gp.roleCount,
                        )
                        Text(
                            text = stringResource(
                                ViewerResourceBridge.stringResByName("social_profile_group_stats", "%1\$s · %2\$s · %3\$s · %4\$s"),
                                membersLabel,
                                rolesLabel,
                                enrollment,
                                feeLabel,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .compactChromeAdaptiveVerticalScroll(columnScope = this),
                    ) {
                        Text(
                            text = gp.charter.ifBlank { stringResource(UiComponentsR.string.social_profile_group_charter_empty) },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
}
