package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureAsset
import app.linkpoint.core.tools.GestureAuthoringFailure
import app.linkpoint.core.tools.GestureEngine
import app.linkpoint.core.tools.GestureStep
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.KeyChord
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalAdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ScopedSoundPreviewEffect
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

/**
 * Loads an existing inventory gesture asset (with loading & retry UI) before presenting
 * [GestureEditorDialog] in edit or read-only mode.
 */
@Composable
fun GestureEditorLoaderDialog(
    host: ViewerHost,
    item: InventoryItem,
    onDismiss: () -> Unit,
) {
    GestureEditorLoaderDialog(
        host = host,
        target = GestureEditorTarget.Item(item),
        onDismiss = onDismiss,
    )
}

/**
 * Resolves an inventory or active gesture [target] (fetching real item metadata when uncached)
 * and loads its gesture asset before presenting [GestureEditorDialog].
 */
@Composable
fun GestureEditorLoaderDialog(
    host: ViewerHost,
    target: GestureEditorTarget,
    onDismiss: () -> Unit,
    inlineInToolPanel: Boolean = false,
    onUnsavedEditsChanged: (Boolean) -> Unit = {},
    onSavingChanged: (Boolean) -> Unit = {},
    externalDismissRequestNonce: Int = 0,
) {
    if (rememberRlvaInventoryLocked(host)) {
        RlvaInventoryLockedModalDialog(
            host = host,
            title = target.displayName.ifBlank {
                stringResource(FeatureInventoryR.string.world_gesture_editor_gesture_fallback_title)
            },
            testTag = "gesture_editor_loader_rlva_locked",
            onDismiss = onDismiss,
        )
        return
    }
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val activeGestures by host.session.activeGestures.collectAsStateWithLifecycle()

    GestureEditorLoaderDialogContent(
        target = target,
        inventory = inv,
        activeGestures = activeGestures,
        onFetchInventoryItem = { itemId ->
            val fetched = host.session.fetchInventoryItems(listOf(itemId))
            val latestInv = host.session.inventory.value
            val raw = fetched.firstOrNull { it.id == itemId } ?: latestInv.findItem(itemId)
            raw?.let { latestInv.resolveItem(it) }
        },
        onFetchGestureAsset = { assetId ->
            host.session.fetchGestureAsset(assetId)
        },
        onDismiss = onDismiss,
        inlineInToolPanel = inlineInToolPanel,
        editorContent = { mode ->
            GestureEditorDialog(
                host = host,
                mode = mode,
                onSaved = { onDismiss() },
                onDismiss = onDismiss,
                inlineInToolPanel = inlineInToolPanel,
                onUnsavedEditsChanged = onUnsavedEditsChanged,
                onSavingChanged = onSavingChanged,
                externalDismissRequestNonce = externalDismissRequestNonce,
            )
        },
    )
}

@Composable
fun GestureEditorLoaderDialogContent(
    target: GestureEditorTarget,
    inventory: InventoryState,
    activeGestures: List<ActiveGesture>,
    onFetchInventoryItem: suspend (UUID) -> InventoryItem?,
    onFetchGestureAsset: suspend (UUID) -> GestureAsset?,
    onDismiss: () -> Unit,
    editorContent: @Composable (GestureEditMode.Edit) -> Unit,
    inlineInToolPanel: Boolean = false,
) {
    val ctx = LocalContext.current
    var loading by remember(target.itemId) { mutableStateOf(true) }
    var loadError by remember(target.itemId) { mutableStateOf<String?>(null) }
    var resolvedItemState by remember(target.itemId) { mutableStateOf<InventoryItem?>(null) }
    var loadedAsset by remember(target.itemId) { mutableStateOf<GestureAsset?>(null) }
    var reloadNonce by remember(target.itemId) { mutableIntStateOf(0) }

    LaunchedEffect(target.itemId, reloadNonce) {
        loading = true
        loadError = null
        loadedAsset = null

        val resolvedItem = when (target) {
            is GestureEditorTarget.Item -> inventory.resolveItem(target.item)

            is GestureEditorTarget.ActiveItem -> {
                val cached = inventory.findItem(target.itemId)
                if (cached != null) {
                    inventory.resolveItem(cached)
                } else {
                    val targetLabel = target.displayName.ifBlank {
                        ctx.getString(FeatureInventoryR.string.world_gesture_editor_gesture_fallback_title)
                    }
                    try {
                        val fetched = onFetchInventoryItem(target.itemId)
                        if (fetched == null) {
                            loadError = ctx.getString(FeatureInventoryR.string.world_gesture_editor_error_load_metadata, targetLabel)
                            loading = false
                            return@LaunchedEffect
                        }
                        inventory.resolveItem(fetched)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        loadError = e.toUserFacingError(
                            ctx,
                            fallbackMessage = ctx.getString(FeatureInventoryR.string.world_gesture_editor_error_load_metadata, targetLabel),
                            logTag = "GestureEditorDialog",
                        )
                        loading = false
                        return@LaunchedEffect
                    }
                }
            }
        }

        resolvedItemState = resolvedItem
        val assetId = resolvedItem.assetId
        if (assetId == null || assetId == Messages.NULL_UUID) {
            loadedAsset = GestureAsset()
            loading = false
            return@LaunchedEffect
        }
        val fetchedAsset = try {
            onFetchGestureAsset(assetId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (fetchedAsset != null) {
            loadedAsset = fetchedAsset
        } else {
            val activeFallback = activeGestures.firstOrNull { it.itemId == resolvedItem.id && it.loaded }
            if (activeFallback != null) {
                loadedAsset = GestureAsset(
                    version = GestureEngine.VERSION,
                    key = activeFallback.key,
                    mask = activeFallback.mask,
                    trigger = activeFallback.trigger,
                    replaceWith = activeFallback.replaceWith,
                    steps = activeFallback.steps,
                )
            } else {
                val gestureLabel = resolvedItem.name
                    .ifBlank { target.displayName }
                    .ifBlank { ctx.getString(FeatureInventoryR.string.world_gesture_editor_gesture_fallback_title) }
                loadError = ctx.getString(FeatureInventoryR.string.world_gesture_editor_load_error, gestureLabel)
            }
        }
        loading = false
    }

    val resolved = resolvedItemState?.let { inventory.resolveItem(it) }
    val asset = loadedAsset
    if (resolved != null && asset != null) {
        val isLibrary = remember(inventory, resolved) { inventory.isLibraryItem(resolved) }
        val readOnlyReason = remember(resolved, isLibrary) {
            GestureEditorLogic.resolveReadOnlyReason(resolved, isLibrary)
        }
        val initiallyActive = remember(activeGestures, resolved.id) {
            activeGestures.any { it.itemId == resolved.id }
        }
        editorContent(
            GestureEditMode.Edit(
                item = resolved,
                initialAsset = asset,
                initiallyActive = initiallyActive,
                readOnly = readOnlyReason != null,
                readOnlyReason = readOnlyReason,
            ),
        )
    } else {
        val loaderTitle = (resolved?.name ?: target.displayName).ifBlank {
            stringResource(FeatureInventoryR.string.world_gesture_editor_gesture_fallback_title)
        }
        val retryButton: @Composable () -> Unit = {
            if (loadError != null && !loading) {
                ThemedButton(
                    onClick = { reloadNonce++ },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("gesture_editor_load_retry"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("action_retry", "Retry")))
                }
            }
        }
        val closeButton: @Composable () -> Unit = {
            ThemedButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_info_close", "Close")))
            }
        }
        val loaderBody: @Composable () -> Unit = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .adaptiveViewportMaxHeight(
                        viewportFraction = 0.35f,
                        minHeight = 96.dp,
                        minCapFloor = 96.dp,
                        fallbackMaxHeight = 220.dp,
                    ),
            ) {
                when {
                    loading -> {
                        LinkpointLoadingState(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = LocalLinkpointDensity.current.controlHorizontalPadding),
                            layout = LinkpointLoadingLayout.Block,
                            label = stringResource(FeatureInventoryR.string.world_gesture_editor_loading),
                        )
                    }

                    loadError != null -> {
                        Text(
                            text = loadError!!,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { liveRegion = LiveRegionMode.Assertive }
                                .testTag("gesture_editor_load_error"),
                        )
                    }
                }
            }
        }
        if (inlineInToolPanel) {
            ResponsiveScreenContainer(
                modifier = Modifier.fillMaxSize(),
                widthPolicy = PanelContentWidthPolicy.READING,
            ) {
                ThemedToolPanel(
                    title = loaderTitle,
                    widthPolicy = PanelContentWidthPolicy.READING,
                    fillHeight = true,
                    weightBody = true,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("gesture_editor_load_dialog"),
                    footer = {
                        ThemedFlowActionRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .shellOverlayBottomPadding(),
                            horizontalArrangement = Arrangement.End,
                            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                            verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                        ) {
                            closeButton()
                            retryButton()
                        }
                    },
                ) {
                    loaderBody()
                }
            }
        } else {
            ThemedDialog(
                title = loaderTitle,
                onDismissRequest = onDismiss,
                modifier = Modifier.testTag("gesture_editor_load_dialog"),
                confirmButton = { retryButton() },
                dismissButton = { closeButton() },
            ) {
                loaderBody()
            }
        }
    }
}

/**
 * Create or Edit an Inventory Gesture (`AssetType = 21`) with structured Animation, Sound, Chat,
 * and Wait steps, inventory asset pickers, local draft preview, and `UpdateGestureAgentInventory`
 * capability upload.
 */
@Composable
fun GestureEditorDialog(
    host: ViewerHost,
    mode: GestureEditMode,
    onSaved: () -> Unit,
    onDismiss: () -> Unit,
    filterDispatcher: CoroutineDispatcher = Dispatchers.Default,
    onFetchFolders: suspend (List<UUID>) -> Unit = { folderIds -> host.session.fetchInventoryFolders(folderIds) },
    inlineInToolPanel: Boolean = false,
    onUnsavedEditsChanged: (Boolean) -> Unit = {},
    onSavingChanged: (Boolean) -> Unit = {},
    externalDismissRequestNonce: Int = 0,
) {
    if (rememberRlvaInventoryLocked(host)) {
        val lockedTitle = when (mode) {
            is GestureEditMode.Create -> stringResource(FeatureInventoryR.string.world_gesture_editor_new_gesture)

            is GestureEditMode.Edit -> mode.item.name.ifBlank {
                stringResource(FeatureInventoryR.string.world_gesture_editor_gesture_fallback_title)
            }
        }
        RlvaInventoryLockedModalDialog(
            host = host,
            title = lockedTitle,
            testTag = "gesture_editor_rlva_locked",
            onDismiss = onDismiss,
        )
        return
    }
    val ctx = LocalContext.current
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val activeGestures by host.session.activeGestures.collectAsStateWithLifecycle()
    val inputConfig by host.worldInput.config.collectAsStateWithLifecycle()
    val crawlProgress by host.session.inventoryCrawlProgress.collectAsStateWithLifecycle()
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val activeLocale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()

    val projectedAnimations = rememberProjectedGestureItems(
        items = inv.items,
        assetType = InventoryActionLogic.ASSET_ANIMATION,
        isCrawling = crawlProgress.isCrawling,
        activeLocaleTags = activeLocaleTags,
        activeLocale = activeLocale,
        filterDispatcher = filterDispatcher,
    )
    val projectedSounds = rememberProjectedGestureItems(
        items = inv.items,
        assetType = InventoryActionLogic.ASSET_SOUND,
        isCrawling = crawlProgress.isCrawling,
        activeLocaleTags = activeLocaleTags,
        activeLocale = activeLocale,
        filterDispatcher = filterDispatcher,
    )

    var animationPickerLoadState by remember { mutableStateOf(AssetPickerLoadState()) }
    var soundPickerLoadState by remember { mutableStateOf(AssetPickerLoadState()) }
    var animationReloadNonce by remember { mutableIntStateOf(0) }
    var soundReloadNonce by remember { mutableIntStateOf(0) }

    suspend fun preloadAssetFolders(
        assetType: Int,
        force: Boolean,
        fallbackError: String,
        onState: (AssetPickerLoadState) -> Unit,
    ) {
        val foldersToLoad = inv.folders.values
            .filter { it.typeDefault == assetType && (force || it.id !in inv.loaded) }
            .map { it.id }
        if (foldersToLoad.isEmpty()) {
            onState(AssetPickerLoadState())
            return
        }
        onState(AssetPickerLoadState(loading = true, error = null))
        val errorMessage = try {
            onFetchFolders(foldersToLoad)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.toUserFacingError(ctx, fallbackMessage = fallbackError, logTag = "GestureEditorDialog")
        }
        onState(AssetPickerLoadState(loading = false, error = errorMessage))
    }

    // Preload Animations (typeDefault == 20) and Sounds (typeDefault == 1) folders for pickers.
    LaunchedEffect(inv.folders.size, animationReloadNonce) {
        preloadAssetFolders(
            assetType = InventoryActionLogic.ASSET_ANIMATION,
            force = animationReloadNonce > 0,
            fallbackError = ctx.getString(FeatureInventoryR.string.world_gesture_editor_error_load_animations),
            onState = { animationPickerLoadState = it },
        )
    }
    LaunchedEffect(inv.folders.size, soundReloadNonce) {
        preloadAssetFolders(
            assetType = InventoryActionLogic.ASSET_SOUND,
            force = soundReloadNonce > 0,
            fallbackError = ctx.getString(FeatureInventoryR.string.world_gesture_editor_error_load_sounds),
            onState = { soundPickerLoadState = it },
        )
    }

    ScopedSoundPreviewEffect(previewController = host.inventorySoundPreviewContract)

    GestureEditorDialogContent(
        mode = mode,
        inventoryItems = emptyList(),
        animationItems = projectedAnimations,
        soundItems = projectedSounds,
        activeGestures = activeGestures,
        keyBindings = inputConfig.keyBindings,
        isCrawling = crawlProgress.isCrawling,
        animationPickerLoadState = animationPickerLoadState,
        soundPickerLoadState = soundPickerLoadState,
        onReloadAnimations = { animationReloadNonce++ },
        onReloadSounds = { soundReloadNonce++ },
        textFieldModifier = { Modifier.worldTextInputFocus(host.worldInput) },
        filterDispatcher = filterDispatcher,
        onPreview = { draftAsset, displayName ->
            host.session.executeGestureSteps(
                gesture = ActiveGesture(
                    itemId = Messages.NULL_UUID,
                    assetId = Messages.NULL_UUID,
                    name = displayName,
                    trigger = draftAsset.trigger,
                    replaceWith = draftAsset.replaceWith,
                    steps = draftAsset.steps,
                    loaded = true,
                ),
                localOnly = true,
                onLocalSound = { soundId -> val _ = host.inventorySoundPreviewContract.play(soundId) },
                onStopLocalPreview = { host.inventorySoundPreviewContract.stop() },
            )
        },
        onPreviewGesture = { draftAsset, displayName, localOnly, onLocalChat ->
            if (!localOnly && !host.gesturesEnabled.value) {
                throw IllegalStateException(ctx.getString(FeatureInventoryR.string.world_gesture_editor_error_gestures_disabled))
            }
            host.session.executeGestureSteps(
                gesture = ActiveGesture(
                    itemId = Messages.NULL_UUID,
                    assetId = Messages.NULL_UUID,
                    name = displayName,
                    trigger = draftAsset.trigger,
                    replaceWith = draftAsset.replaceWith,
                    steps = draftAsset.steps,
                    loaded = true,
                ),
                localOnly = localOnly,
                onLocalChat = onLocalChat,
                onLocalSound = { soundId -> val _ = host.inventorySoundPreviewContract.play(soundId) },
                onStopLocalPreview = { host.inventorySoundPreviewContract.stop() },
            )
        },
        onStopPreview = { host.inventorySoundPreviewContract.stop() },
        onSave = { name, description, asset, active ->
            when (mode) {
                is GestureEditMode.Create -> {
                    val _ = host.session.createGestureAsync(
                        folderId = mode.folderId,
                        name = name.trim(),
                        asset = asset,
                        description = description.trim(),
                        activate = active,
                    )
                }

                is GestureEditMode.Edit -> {
                    val assetChanged = asset.key != mode.initialAsset.key ||
                        asset.mask != mode.initialAsset.mask ||
                        asset.trigger != mode.initialAsset.trigger ||
                        asset.replaceWith != mode.initialAsset.replaceWith ||
                        asset.steps != mode.initialAsset.steps
                    var latestItem = mode.item
                    if (assetChanged) {
                        val newAssetId = host.session.saveGestureAsset(mode.item, asset)
                        if (newAssetId != null) {
                            latestItem = latestItem.copy(assetId = newAssetId)
                        }
                    }
                    if (description != mode.item.description) {
                        latestItem = host.session.updateInventoryItemPropertiesAsync(
                            itemId = mode.item.id,
                            update = InventoryItemPropertiesUpdate(description = description.trim().take(127)),
                        )
                    }
                    if (active != mode.initiallyActive) {
                        if (active) {
                            host.session.activateGesture(latestItem)
                        } else {
                            host.session.deactivateGesture(latestItem.id)
                        }
                    }
                }
            }
            onSaved()
        },
        onDismiss = onDismiss,
        inlineInToolPanel = inlineInToolPanel,
        onUnsavedEditsChanged = onUnsavedEditsChanged,
        onSavingChanged = onSavingChanged,
        externalDismissRequestNonce = externalDismissRequestNonce,
    )
}

@Composable
private fun GesturePreviewLifecycleEffect(onStop: () -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnStop by rememberUpdatedState(onStop)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                currentOnStop()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            currentOnStop()
        }
    }
}

@Composable
fun GestureEditorDialogContent(
    mode: GestureEditMode,
    inventoryItems: List<InventoryItem>,
    onPreview: suspend (GestureAsset, String) -> Unit,
    onSave: suspend (name: String, description: String, asset: GestureAsset, active: Boolean) -> Unit,
    onDismiss: () -> Unit,
    onPreviewGesture: (suspend (asset: GestureAsset, displayName: String, localOnly: Boolean, onLocalChat: (String) -> Unit) -> Unit)? = null,
    onStopPreview: () -> Unit = {},
    animationItems: List<InventoryItem>? = null,
    soundItems: List<InventoryItem>? = null,
    activeGestures: List<ActiveGesture> = emptyList(),
    keyBindings: Map<WorldAction, List<KeyChord>> = emptyMap(),
    isCrawling: Boolean = false,
    animationPickerLoadState: AssetPickerLoadState = AssetPickerLoadState(),
    soundPickerLoadState: AssetPickerLoadState = AssetPickerLoadState(),
    onReloadAnimations: (() -> Unit)? = null,
    onReloadSounds: (() -> Unit)? = null,
    textFieldModifier: () -> Modifier = { Modifier },
    // Seam for tests: off-main-thread projection and step-picker filtering run on this
    // dispatcher. Production keeps the Dispatchers.Default default; tests can inject a
    // dedicated dispatcher so filtering does not starve on the shared pool under CI load.
    filterDispatcher: CoroutineDispatcher = Dispatchers.Default,
    inlineInToolPanel: Boolean = false,
    onUnsavedEditsChanged: (Boolean) -> Unit = {},
    onSavingChanged: (Boolean) -> Unit = {},
    externalDismissRequestNonce: Int = 0,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val isCreate = mode is GestureEditMode.Create
    val isReadOnly = mode is GestureEditMode.Edit && mode.readOnly
    val readOnlyReason = (mode as? GestureEditMode.Edit)?.readOnlyReason
    val defaultNewGestureName = stringResource(FeatureInventoryR.string.world_gesture_editor_new_gesture)

    var name by remember(mode, defaultNewGestureName) {
        mutableStateOf(
            when (mode) {
                is GestureEditMode.Create -> defaultNewGestureName
                is GestureEditMode.Edit -> mode.item.name
            },
        )
    }
    var description by remember(mode) {
        mutableStateOf(
            when (mode) {
                is GestureEditMode.Create -> ""
                is GestureEditMode.Edit -> mode.item.description
            },
        )
    }
    var trigger by remember(mode) {
        mutableStateOf(
            when (mode) {
                is GestureEditMode.Create -> ""
                is GestureEditMode.Edit -> mode.initialAsset.trigger
            },
        )
    }
    var replaceWith by remember(mode) {
        mutableStateOf(
            when (mode) {
                is GestureEditMode.Create -> ""
                is GestureEditMode.Edit -> mode.initialAsset.replaceWith
            },
        )
    }
    var steps by remember(mode) {
        mutableStateOf(
            when (mode) {
                is GestureEditMode.Create -> emptyList()
                is GestureEditMode.Edit -> mode.initialAsset.steps
            },
        )
    }
    var active by remember(mode) {
        mutableStateOf(
            when (mode) {
                is GestureEditMode.Create -> false
                is GestureEditMode.Edit -> mode.initiallyActive
            },
        )
    }
    var shortcutKey by remember(mode) {
        mutableIntStateOf(
            when (mode) {
                is GestureEditMode.Create -> GestureEngine.KEY_NONE
                is GestureEditMode.Edit -> mode.initialAsset.key
            },
        )
    }
    var shortcutMask by remember(mode) {
        mutableIntStateOf(
            when (mode) {
                is GestureEditMode.Create -> GestureEngine.MASK_NONE
                is GestureEditMode.Edit -> mode.initialAsset.mask
            },
        )
    }

    var saving by remember { mutableStateOf(false) }
    var previewing by remember { mutableStateOf(false) }
    var previewJob by remember { mutableStateOf<Job?>(null) }
    var broadcastLivePreview by remember(mode) { mutableStateOf(false) }
    var localPreviewLines by remember(mode) { mutableStateOf<List<String>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }

    GesturePreviewLifecycleEffect {
        previewJob?.cancel()
        previewJob = null
        previewing = false
        onStopPreview()
    }
    var deletedStepUndo by remember(mode) { mutableStateOf<DeletedGestureStep?>(null) }
    var showDiscardConfirm by remember(mode) { mutableStateOf(false) }
    var stepEditorRequest by remember { mutableStateOf<GestureStepEditorRequest?>(null) }

    val hasUnsavedEdits = GestureEditorLogic.hasUnsavedEdits(
        mode = mode,
        name = name,
        description = description,
        trigger = trigger,
        replaceWith = replaceWith,
        steps = steps,
        active = active,
        defaultNewGestureName = defaultNewGestureName,
        key = shortcutKey,
        mask = shortcutMask,
    )
    val editingItemId = (mode as? GestureEditMode.Edit)?.item?.id
    val hotkeyConflicts = remember(shortcutKey, shortcutMask, editingItemId, activeGestures, keyBindings) {
        GestureEditorLogic.findHotkeyConflicts(
            key = shortcutKey,
            mask = shortcutMask,
            editingItemId = editingItemId,
            activeGestures = activeGestures,
            keyBindings = keyBindings,
        )
    }
    val canSave = GestureEditorLogic.canSave(
        mode = mode,
        name = name,
        hasUnsavedEdits = hasUnsavedEdits,
        saving = saving,
        steps = steps,
    )
    val fieldsEnabled = !isReadOnly && !saving

    val dismissAction = GestureEditorLogic.dismissAction(saving = saving, hasUnsavedEdits = hasUnsavedEdits)
    val requestDismiss = {
        when (dismissAction) {
            GestureEditorDismissAction.BLOCK -> Unit

            GestureEditorDismissAction.CONFIRM_DISCARD -> showDiscardConfirm = true

            GestureEditorDismissAction.DISMISS -> {
                deletedStepUndo = null
                onDismiss()
            }
        }
    }

    LaunchedEffect(hasUnsavedEdits) { onUnsavedEditsChanged(hasUnsavedEdits) }
    LaunchedEffect(saving) { onSavingChanged(saving) }
    DisposableEffect(Unit) {
        onDispose {
            onUnsavedEditsChanged(false)
            onSavingChanged(false)
        }
    }
    var lastHandledExternalDismissNonce by remember { mutableIntStateOf(externalDismissRequestNonce) }
    LaunchedEffect(externalDismissRequestNonce) {
        if (externalDismissRequestNonce > lastHandledExternalDismissNonce) {
            lastHandledExternalDismissNonce = externalDismissRequestNonce
            requestDismiss()
        }
    }

    val dialogTitle = when (mode) {
        is GestureEditMode.Create -> defaultNewGestureName

        is GestureEditMode.Edit -> if (isReadOnly) {
            stringResource(FeatureInventoryR.string.world_gesture_editor_title_inspect, mode.item.name)
        } else {
            stringResource(FeatureInventoryR.string.world_gesture_editor_title_edit, mode.item.name)
        }
    }

    val saveButtonContent: @Composable () -> Unit = {
        GestureEditorSaveButton(
            canSave = canSave,
            saving = saving,
            isCreate = isCreate,
            onClick = {
                scope.launch {
                    saving = true
                    error = null
                    deletedStepUndo = null
                    try {
                        val built = GestureEditorLogic.buildAsset(
                            mode = mode,
                            trigger = trigger,
                            replaceWith = replaceWith,
                            steps = steps,
                            key = shortcutKey,
                            mask = shortcutMask,
                        )
                        onSave(name, description, built, active)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = if (e is GestureAuthoringFailure) {
                            e.formatLocalized(ctx)
                        } else {
                            e.toUserFacingError(
                                ctx,
                                fallbackResId = FeatureInventoryR.string.world_gesture_editor_error_save_failed,
                                logTag = "GestureEditorDialog",
                            )
                        }
                    } finally {
                        saving = false
                    }
                }
            },
        )
    }

    val dismissButtonContent: @Composable () -> Unit = {
        GestureEditorSecondaryActions(
            saving = saving,
            previewing = previewing,
            hasSteps = steps.isNotEmpty(),
            isReadOnly = isReadOnly,
            onTogglePreview = {
                if (previewing) {
                    previewJob?.cancel()
                    previewJob = null
                    onStopPreview()
                    previewing = false
                } else {
                    localPreviewLines = emptyList()
                    previewJob = scope.launch {
                        previewing = true
                        error = null
                        try {
                            val draft = GestureEditorLogic.buildAsset(
                                mode = mode,
                                trigger = trigger,
                                replaceWith = replaceWith,
                                steps = steps,
                                key = shortcutKey,
                                mask = shortcutMask,
                            )
                            val displayName = name.ifBlank {
                                ctx.getString(FeatureInventoryR.string.world_gesture_editor_preview_fallback_name)
                            }
                            if (onPreviewGesture != null) {
                                onPreviewGesture(
                                    draft,
                                    displayName,
                                    !broadcastLivePreview,
                                ) { line ->
                                    localPreviewLines = localPreviewLines + line
                                }
                            } else {
                                onPreview(draft, displayName)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.toUserFacingError(
                                ctx,
                                fallbackResId = FeatureInventoryR.string.world_gesture_editor_error_preview_failed,
                                logTag = "GestureEditorDialog",
                            )
                        } finally {
                            previewing = false
                            previewJob = null
                        }
                    }
                }
            },
            onCancel = requestDismiss,
        )
    }

    val editorBodyContent: @Composable () -> Unit = {
        Column(
            modifier = if (inlineInToolPanel) Modifier.fillMaxSize() else Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            error?.let { err ->
                LinkpointInlineStatusBanner(
                    feedback = AsyncActionFeedback.Error(err),
                    onDismiss = { error = null },
                    testTag = "gesture_editor_error",
                )
            }
            deletedStepUndo?.let { deleted ->
                val stepLabel = stringResource(GestureEditorLogic.stepTypeLabelRes(deleted.step))
                LinkpointInlineStatusBanner(
                    feedback = AsyncActionFeedback.Success(
                        stringResource(
                            FeatureInventoryR.string.world_gesture_editor_step_removed_banner,
                            deleted.index + 1,
                            stepLabel,
                        ),
                    ),
                    onDismiss = {
                        steps = GestureEditorLogic.restoreStep(steps, deleted)
                        deletedStepUndo = null
                    },
                    dismissLabel = stringResource(FeatureInventoryR.string.world_gesture_editor_action_undo),
                    testTag = "gesture_editor_undo_banner",
                )
            }
            val twoColumn = !inlineInToolPanel && LocalAdaptiveDialogSpec.current.twoColumn
            val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
            val densityTokens = LocalLinkpointLook.current.densityTokens
            val metadataScrollState = rememberScrollState()
            val stepsScrollState = rememberScrollState()
            val singleColumnScrollState = rememberScrollState()
            MovableTwoPaneContainer(
                useTwoPane = twoColumn,
                layoutKey = Pair(twoColumn, isUnifiedScroll),
                twoPaneModifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                stackedModifier = if (isUnifiedScroll) {
                    Modifier.fillMaxWidth()
                } else {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = inlineInToolPanel)
                        .verticalScroll(singleColumnScrollState)
                },
                primaryTwoPaneModifier = {
                    Modifier
                        .weight(1f)
                        .verticalScroll(metadataScrollState)
                },
                secondaryTwoPaneModifier = {
                    Modifier
                        .weight(1f)
                        .verticalScroll(stepsScrollState)
                },
                horizontalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                primaryContent = { paneModifier ->
                    Column(
                        modifier = paneModifier.testTag("gesture_editor_metadata_pane"),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        if (isReadOnly) {
                            ThemedInlineStatusBanner(
                                message = readOnlyReason?.let { stringResource(it.messageRes) }
                                    ?: stringResource(FeatureInventoryR.string.world_gesture_editor_readonly_generic),
                                tone = StatusBadgeTone.NEUTRAL,
                                icon = LinkpointIcons.System.Locked,
                                liveRegionMode = LiveRegionMode.Assertive,
                                modifier = Modifier.testTag("gesture_editor_readonly_notice"),
                            )
                        }

                        GestureEditorMetadataFields(
                            isCreate = isCreate,
                            name = name,
                            onNameChange = { name = it },
                            description = description,
                            onDescriptionChange = { description = it },
                            trigger = trigger,
                            onTriggerChange = { trigger = it },
                            replaceWith = replaceWith,
                            onReplaceWithChange = { replaceWith = it },
                            shortcutKey = shortcutKey,
                            shortcutMask = shortcutMask,
                            hotkeyConflicts = hotkeyConflicts,
                            onSelectKey = { nextKey ->
                                shortcutKey = nextKey
                                if (nextKey == GestureEngine.KEY_NONE) {
                                    shortcutMask = GestureEngine.MASK_NONE
                                }
                            },
                            onSelectMask = { nextMask -> shortcutMask = nextMask },
                            onClearShortcut = {
                                shortcutKey = GestureEngine.KEY_NONE
                                shortcutMask = GestureEngine.MASK_NONE
                            },
                            active = active,
                            onActiveChange = { active = it },
                            enabled = fieldsEnabled,
                            textFieldModifier = textFieldModifier,
                        )

                        GestureEditorPreviewControls(
                            broadcastLivePreview = broadcastLivePreview,
                            onBroadcastLivePreviewChange = { broadcastLivePreview = it },
                            enabled = !saving && !previewing,
                            localPreviewLines = localPreviewLines,
                        )
                    }
                },
                secondaryContent = { paneModifier ->
                    GestureEditorStepsPane(
                        paneModifier = paneModifier,
                        twoColumn = twoColumn,
                        isCreate = isCreate,
                        isReadOnly = isReadOnly,
                        fieldsEnabled = fieldsEnabled,
                        hasUnsavedEdits = hasUnsavedEdits,
                        steps = steps,
                        onAddStepKind = { kind -> stepEditorRequest = GestureStepEditorRequest(kind) },
                        onEditStep = { index, step ->
                            val kind = when (step) {
                                is GestureStep.Animation -> GestureStepKind.ANIMATION
                                is GestureStep.Sound -> GestureStepKind.SOUND
                                is GestureStep.Chat -> GestureStepKind.CHAT
                                is GestureStep.Wait -> GestureStepKind.WAIT
                            }
                            stepEditorRequest = GestureStepEditorRequest(
                                kind = kind,
                                editIndex = index,
                                initialStep = step,
                            )
                        },
                        onMoveUp = { index -> steps = GestureEditorLogic.moveStep(steps, index, index - 1) },
                        onMoveDown = { index -> steps = GestureEditorLogic.moveStep(steps, index, index + 1) },
                        onDeleteStep = { index, step ->
                            deletedStepUndo = DeletedGestureStep(step = step, index = index)
                            steps = GestureEditorLogic.removeStep(steps, index)
                        },
                    )
                },
            )
        }
    }

    if (inlineInToolPanel) {
        ResponsiveScreenContainer(
            modifier = Modifier.fillMaxSize(),
            widthPolicy = PanelContentWidthPolicy.READING,
        ) {
            ThemedToolPanel(
                title = dialogTitle,
                widthPolicy = PanelContentWidthPolicy.READING,
                fillHeight = true,
                weightBody = true,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("gesture_editor_dialog"),
                footer = {
                    ThemedFlowActionRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .shellOverlayBottomPadding(),
                        horizontalArrangement = Arrangement.End,
                        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                        verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    ) {
                        dismissButtonContent()
                        saveButtonContent()
                    }
                },
            ) {
                editorBodyContent()
            }
        }
    } else {
        ThemedDialog(
            title = dialogTitle,
            onDismissRequest = requestDismiss,
            canDismiss = dismissAction == GestureEditorDismissAction.DISMISS,
            onDismissBlocked = {
                if (dismissAction == GestureEditorDismissAction.CONFIRM_DISCARD) {
                    showDiscardConfirm = true
                }
            },
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            scrollableBody = false,
            modifier = Modifier.testTag("gesture_editor_dialog"),
            confirmButton = { saveButtonContent() },
            dismissButton = { dismissButtonContent() },
        ) {
            editorBodyContent()
        }
    }

    stepEditorRequest?.let { req ->
        GestureStepEditorDialog(
            request = req,
            inventoryItems = inventoryItems,
            animationItems = animationItems,
            soundItems = soundItems,
            isCrawling = isCrawling,
            animationPickerLoadState = animationPickerLoadState,
            soundPickerLoadState = soundPickerLoadState,
            onReloadAnimations = onReloadAnimations,
            onReloadSounds = onReloadSounds,
            textFieldModifier = textFieldModifier,
            filterDispatcher = filterDispatcher,
            onConfirm = { newStep ->
                steps = if (req.editIndex != null) {
                    GestureEditorLogic.updateStep(steps, req.editIndex, newStep)
                } else {
                    GestureEditorLogic.addStep(steps, newStep)
                }
                stepEditorRequest = null
            },
            onDismiss = { stepEditorRequest = null },
        )
    }

    if (showDiscardConfirm) {
        val displayName = when (mode) {
            is GestureEditMode.Edit -> mode.item.name
            is GestureEditMode.Create -> name.trim().ifBlank { defaultNewGestureName }
        }
        ConfirmDestructiveDialog(
            title = stringResource(FeatureInventoryR.string.world_gesture_editor_discard_title),
            message = stringResource(FeatureInventoryR.string.world_gesture_editor_discard_message, displayName),
            confirmLabel = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_discard_confirm", "Discard")),
            dismissLabel = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_discard_keep", "Keep editing")),
            onConfirm = {
                showDiscardConfirm = false
                deletedStepUndo = null
                onDismiss()
            },
            onDismiss = { showDiscardConfirm = false },
            confirmTestTag = "gesture_discard_confirm",
            dismissTestTag = "gesture_discard_cancel",
        )
    }
}

@Composable
private fun GestureEditorSaveButton(
    canSave: Boolean,
    saving: Boolean,
    isCreate: Boolean,
    onClick: () -> Unit,
) {
    ThemedButton(
        enabled = canSave,
        onClick = onClick,
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("gesture_editor_save_button"),
    ) {
        if (saving) {
            LinkpointLoadingState(
                layout = LinkpointLoadingLayout.Inline,
                size = 16.dp,
                label = stringResource(FeatureInventoryR.string.world_gesture_editor_saving),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
            Text(stringResource(FeatureInventoryR.string.commerce_inventory_shopping_too_saving))
        } else {
            Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
            Text(
                if (isCreate) {
                    stringResource(FeatureInventoryR.string.world_gesture_editor_action_create)
                } else {
                    stringResource(ViewerResourceBridge.stringResByName("world_gesture_editor_action_save", "Save"))
                },
            )
        }
    }
}

@Composable
private fun GestureEditorSecondaryActions(
    saving: Boolean,
    previewing: Boolean,
    hasSteps: Boolean,
    isReadOnly: Boolean,
    onTogglePreview: () -> Unit,
    onCancel: () -> Unit,
) {
    ThemedFlowActionRow(
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        fillMaxWidth = false,
    ) {
        ThemedButton(
            enabled = !saving && (previewing || hasSteps),
            onClick = onTogglePreview,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("gesture_editor_preview_button"),
            variant = if (previewing) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
            selected = previewing,
            // ui-audio-quiet: gesture preview button avoids masking previewed gesture sound
            playInteractionSound = false,
        ) {
            Icon(
                imageVector = if (previewing) LinkpointIcons.Media.Stop else LinkpointIcons.Media.Play,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
            Text(
                if (previewing) {
                    stringResource(FeatureInventoryR.string.world_gesture_editor_action_stop)
                } else {
                    stringResource(FeatureInventoryR.string.world_gesture_editor_action_preview)
                },
            )
        }
        ThemedButton(
            enabled = !saving,
            onClick = onCancel,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("gesture_editor_cancel_button"),
            variant = ThemedButtonVariant.TEXT,
        ) {
            Text(
                if (isReadOnly) {
                    stringResource(ViewerResourceBridge.stringResByName("social_info_close", "Close"))
                } else {
                    stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_cancel", "Cancel"))
                },
            )
        }
    }
}

@Composable
private fun GestureEditorStepsPane(
    paneModifier: Modifier,
    twoColumn: Boolean,
    isCreate: Boolean,
    isReadOnly: Boolean,
    fieldsEnabled: Boolean,
    hasUnsavedEdits: Boolean,
    steps: List<GestureStep>,
    onAddStepKind: (GestureStepKind) -> Unit,
    onEditStep: (Int, GestureStep) -> Unit,
    onMoveUp: (Int) -> Unit,
    onMoveDown: (Int) -> Unit,
    onDeleteStep: (Int, GestureStep) -> Unit,
) {
    val contentCs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = paneModifier.testTag("gesture_editor_steps_pane"),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        if (!twoColumn) {
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        }

        ThemedFlowActionRow(
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedSectionTitle(
                title = stringResource(
                    FeatureInventoryR.string.world_gesture_editor_steps_header,
                    steps.size,
                    GestureEditorLogic.MAX_STEPS,
                ),
                modifier = Modifier.testTag("gesture_editor_steps_header"),
            )
            if (hasUnsavedEdits && !isReadOnly) {
                Text(
                    text = if (isCreate) {
                        stringResource(FeatureInventoryR.string.world_gesture_editor_status_draft)
                    } else {
                        stringResource(FeatureInventoryR.string.world_gesture_editor_status_unsaved)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.primary,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        if (!isReadOnly) {
            val canAddStep = fieldsEnabled && steps.size < GestureEditorLogic.MAX_STEPS
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
            ) {
                ThemedButton(
                    enabled = canAddStep,
                    onClick = { onAddStepKind(GestureStepKind.ANIMATION) },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("gesture_editor_add_animation"),
                ) {
                    Icon(LinkpointIcons.Avatar.Animation, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(ViewerResourceBridge.stringResByName("world_gesture_editor_add_animation", "Animation")))
                }
                ThemedButton(
                    enabled = canAddStep,
                    onClick = { onAddStepKind(GestureStepKind.SOUND) },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("gesture_editor_add_sound"),
                ) {
                    Icon(LinkpointIcons.Media.VolumeOn, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(ViewerResourceBridge.stringResByName("world_gesture_editor_step_sound", "Sound")))
                }
                ThemedButton(
                    enabled = canAddStep,
                    onClick = { onAddStepKind(GestureStepKind.CHAT) },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("gesture_editor_add_chat"),
                ) {
                    Icon(LinkpointIcons.Comms.ChatThread, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(ViewerResourceBridge.stringResByName("world_gesture_editor_step_chat", "Chat")))
                }
                ThemedButton(
                    enabled = canAddStep,
                    onClick = { onAddStepKind(GestureStepKind.WAIT) },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("gesture_editor_add_wait"),
                ) {
                    Icon(LinkpointIcons.Status.HourglassBottom, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(ViewerResourceBridge.stringResByName("world_gesture_editor_step_wait", "Wait")))
                }
            }
        }

        if (steps.isEmpty()) {
            Text(
                text = stringResource(FeatureInventoryR.string.world_gesture_editor_empty_steps),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("gesture_editor_empty_steps"),
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing)) {
                steps.forEachIndexed { index, step ->
                    GestureStepRow(
                        index = index,
                        totalCount = steps.size,
                        step = step,
                        enabled = fieldsEnabled,
                        readOnly = isReadOnly,
                        onEdit = { onEditStep(index, step) },
                        onMoveUp = { onMoveUp(index) },
                        onMoveDown = { onMoveDown(index) },
                        onDelete = { onDeleteStep(index, step) },
                    )
                }
            }
        }
    }
}

@Composable
private fun GestureEditorPreviewControls(
    broadcastLivePreview: Boolean,
    onBroadcastLivePreviewChange: (Boolean) -> Unit,
    enabled: Boolean,
    localPreviewLines: List<String>,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSwitchRow(
        title = stringResource(FeatureInventoryR.string.world_gesture_editor_live_preview_title),
        summary = if (broadcastLivePreview) {
            stringResource(FeatureInventoryR.string.world_gesture_editor_live_preview_summary_live)
        } else {
            stringResource(FeatureInventoryR.string.world_gesture_editor_live_preview_summary_local)
        },
        checked = broadcastLivePreview,
        onCheckedChange = onBroadcastLivePreviewChange,
        enabled = enabled,
        modifier = Modifier.testTag("gesture_editor_live_preview_switch"),
    )

    if (localPreviewLines.isNotEmpty()) {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            shape = LocalLinkpointLook.current.tileShape,
            containerColor = cs.surfaceContainerHigh,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("gesture_editor_local_preview_output"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                ThemedSectionTitle(
                    title = stringResource(FeatureInventoryR.string.world_gesture_editor_local_preview_header),
                    fillMaxWidth = true,
                )
                localPreviewLines.forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun GestureStepRow(
    index: Int,
    totalCount: Int,
    step: GestureStep,
    enabled: Boolean,
    readOnly: Boolean,
    onEdit: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    val icon = when (step) {
        is GestureStep.Animation -> LinkpointIcons.Avatar.Animation
        is GestureStep.Sound -> LinkpointIcons.Media.VolumeOn
        is GestureStep.Chat -> LinkpointIcons.Comms.ChatThread
        is GestureStep.Wait -> LinkpointIcons.Status.HourglassBottom
    }
    val stepTypeLabel = stringResource(GestureEditorLogic.stepTypeLabelRes(step))
    val stepSummaryText = GestureEditorLogic.stepSummary(
        step = step,
        secondsTemplate = stringResource(FeatureInventoryR.string.world_gesture_editor_wait_seconds_template),
        untilAnimationsLabel = stringResource(FeatureInventoryR.string.world_gesture_editor_wait_until_animations),
        waitCombinerTemplate = stringResource(ViewerResourceBridge.stringResByName("world_gesture_editor_wait_combined_template", "%1\$s + %2\$s")),
        locale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale(),
    )
    ThemedSurface(
        shape = LocalLinkpointLook.current.tileShape,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("gesture_editor_step_$index"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentCs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("world_gesture_editor_step_numbered_label", "%1\$d. %2\$s"), index + 1, stepTypeLabel),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stepSummaryText,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!readOnly) {
                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = 0.dp,
                    verticalSpacing = 4.dp,
                    horizontalArrangement = Arrangement.End,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedIconButton(
                        onClick = onMoveUp,
                        enabled = enabled && index > 0,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("gesture_editor_step_up_$index"),
                    ) {
                        Icon(
                            LinkpointIcons.Nav.ArrowUpward,
                            contentDescription = stringResource(FeatureInventoryR.string.world_gesture_editor_step_move_up_cd, index + 1),
                        )
                    }
                    ThemedIconButton(
                        onClick = onMoveDown,
                        enabled = enabled && index < totalCount - 1,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("gesture_editor_step_down_$index"),
                    ) {
                        Icon(
                            LinkpointIcons.Nav.ArrowDownward,
                            contentDescription = pluralStringResource(FeatureInventoryR.plurals.world_gesture_editor_step_move_down_cd, index + 1, index + 1),
                        )
                    }
                    ThemedIconButton(
                        onClick = onEdit,
                        enabled = enabled,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("gesture_editor_step_edit_$index"),
                    ) {
                        Icon(
                            LinkpointIcons.Action.Edit,
                            contentDescription = stringResource(FeatureInventoryR.string.world_gesture_editor_step_edit_cd, index + 1),
                        )
                    }
                    ThemedIconButton(
                        onClick = onDelete,
                        enabled = enabled,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("gesture_editor_step_delete_$index"),
                    ) {
                        Icon(
                            LinkpointIcons.Action.Trash,
                            contentDescription = stringResource(FeatureInventoryR.string.world_gesture_editor_step_delete_cd, index + 1),
                            tint = contentCs.error,
                        )
                    }
                }
            }
        }
    }
}
