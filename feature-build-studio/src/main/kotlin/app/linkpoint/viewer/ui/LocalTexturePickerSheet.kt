package app.linkpoint.viewer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.image.LocalTextureStore
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalAdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.UNDO_SNACKBAR_TIMEOUT_MS
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.resolveUndoSnackbarTimeoutMs
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.viewportBoundedHeightIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/**
 * Local Texture picker sheet for Build Studio and Offline Studio (Firestorm Local Texture parity).
 *
 * Accepts an injectable [LocalTextureStore] so it operates both offline (backed by a project-scoped
 * `StudioLocalAssetStore` with no active `ViewerSession`) and online inside a grid session.
 */
@Composable
fun LocalTexturePickerSheet(
    host: ViewerHost,
    onApplyLocalTexture: (LocalTextureEntry) -> Boolean,
    onPromoteToUpload: ((UUID) -> Unit)?,
    onDismiss: () -> Unit,
    textureStore: LocalTextureStore = host.session.localTextures,
    undoTimeoutMs: Long = UNDO_SNACKBAR_TIMEOUT_MS,
    initialImporting: Boolean = false,
) {
    val dependencies = remember(host) { LocalTexturePickerDependencies.live(host) }
    LocalTexturePickerSheet(
        textureStore = textureStore,
        onApplyLocalTexture = onApplyLocalTexture,
        onPromoteToUpload = onPromoteToUpload,
        onDismiss = onDismiss,
        onRemoveLocalTexture = host::removeLocalTexture,
        onEvictLocalTextureIds = host::evictLocalTextureIds,
        dependencies = dependencies,
        undoTimeoutMs = undoTimeoutMs,
        initialImporting = initialImporting,
    )
}

@Composable
fun LocalTexturePickerSheet(
    textureStore: LocalTextureStore,
    onApplyLocalTexture: (LocalTextureEntry) -> Boolean,
    onPromoteToUpload: ((UUID) -> Unit)? = null,
    onDismiss: () -> Unit,
    onRemoveLocalTexture: (UUID) -> Unit = { id -> val _ = textureStore.removeTexture(id) },
    onEvictLocalTextureIds: (Collection<UUID>) -> Unit = {},
    dependencies: LocalTexturePickerDependencies = LocalTexturePickerDependencies(),
    undoTimeoutMs: Long = UNDO_SNACKBAR_TIMEOUT_MS,
    initialImporting: Boolean = false,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val accessibilityManager = LocalAccessibilityManager.current
    val entries by textureStore.activeEntries.collectAsStateWithLifecycle()
    LaunchedEffect(textureStore) {
        (textureStore as? StudioLocalAssetStore)?.ensureLoadedAsync()
    }

    val cameraCaptureFocusRequester = remember { FocusRequester() }
    var showCameraDialog by remember { mutableStateOf(false) }
    var showSketchpadDialog by remember { mutableStateOf(false) }
    var sketchpadInitialEntryId by remember { mutableStateOf<UUID?>(null) }
    var isImporting by remember { mutableStateOf(initialImporting) }
    var statusError by remember { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var pendingRemoval by remember { mutableStateOf<LocalTextureEntry?>(null) }
    val pendingRemovalIdRef = remember { AtomicReference<UUID?>(null) }
    var pendingRemovalJob by remember { mutableStateOf<Job?>(null) }

    fun flushPendingRemoval() {
        pendingRemovalJob?.cancel()
        pendingRemovalJob = null
        pendingRemoval = null
        pendingRemovalIdRef.getAndSet(null)?.let { id ->
            onRemoveLocalTexture(id)
        }
    }

    fun undoPendingRemoval() {
        pendingRemovalJob?.cancel()
        pendingRemovalJob = null
        pendingRemovalIdRef.set(null)
        pendingRemoval = null
        statusNotice = null
    }

    fun scheduleRemoval(entry: LocalTextureEntry) {
        flushPendingRemoval()
        pendingRemoval = entry
        pendingRemovalIdRef.set(entry.id)
        val effectiveTimeoutMs = resolveUndoSnackbarTimeoutMs(
            baseTimeoutMs = undoTimeoutMs,
            composeAccessibilityManager = accessibilityManager,
        )
        pendingRemovalJob = scope.launch {
            delay(effectiveTimeoutMs)
            pendingRemovalIdRef.getAndSet(null)?.let { id ->
                onRemoveLocalTexture(id)
            }
            pendingRemoval = null
            pendingRemovalJob = null
        }
    }

    fun applyAndMaybeDismiss(entry: LocalTextureEntry) {
        if (onApplyLocalTexture(entry)) {
            statusError = null
            flushPendingRemoval()
            onDismiss()
        } else {
            statusError = ctx.getString(BuildStudioR.string.world_build_studio_local_texture_apply_failed)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            pendingRemovalJob?.cancel()
            pendingRemovalIdRef.getAndSet(null)?.let { id ->
                onRemoveLocalTexture(id)
            }
        }
    }

    var localCameraPermissionRequested by remember { mutableStateOf(false) }
    val cameraPermissionRequester = rememberCameraPermissionRequester(
        reason = CameraPermissionReason.TEXTURE_CAPTURE,
        hasRequestedPermission = {
            dependencies.hasRequestedCameraPermission() || localCameraPermissionRequested
        },
        markPermissionRequested = {
            localCameraPermissionRequested = true
            dependencies.markCameraPermissionRequested()
        },
        onGranted = {
            statusNotice = null
            statusError = null
            showCameraDialog = true
        },
        onDenied = {
            statusNotice = null
            statusError = ctx.getString(ViewerResourceBridge.stringResByName("upload_camera_permission_denied", "Camera permission is required to capture a texture photo. You can still use Photo Picker or Files without camera permission."))
        },
    )

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null || isImporting) return@rememberLauncherForActivityResult
        statusError = null
        statusNotice = null
        isImporting = true
        scope.launch {
            val registered = try {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val label = "local_${System.currentTimeMillis() / 1000L}"
                        LocalTextureBitmapHelper.registerUri(
                            context = ctx,
                            registry = textureStore,
                            uri = uri,
                            displayName = label,
                        )
                    }.getOrNull()
                }
            } finally {
                isImporting = false
            }
            if (registered != null) {
                val (entry, evicted) = registered
                onEvictLocalTextureIds(evicted)
                applyAndMaybeDismiss(entry)
            } else {
                statusError = ctx.getString(ViewerResourceBridge.stringResByName("world_build_studio_local_texture_load_failed", "Could not load selected image as a Local Texture."))
            }
        }
    }

    val visibleEntries = remember(entries, pendingRemoval) {
        val hiddenId = pendingRemoval?.id
        if (hiddenId == null) entries else entries.filterNot { it.id == hiddenId }
    }

    ThemedDialog(
        title = viewerStringResource("world_build_studio_local_texture_title", "Local Texture Preview (L\$0)"),
        onDismissRequest = {
            if (!isImporting) {
                flushPendingRemoval()
                onDismiss()
            }
        },
        canDismiss = !isImporting,
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        compactBodyHeaderReserve = 160.dp,
        scrollableBody = false,
        dismissButton = {
            ThemedButton(
                enabled = !isImporting,
                onClick = {
                    flushPendingRemoval()
                    onDismiss()
                },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("local_texture_picker_close"),
            ) {
                Text(viewerStringResource("world_build_studio_close", "Close"))
            }
        },
        confirmButton = {},
    ) {
        val contentCs = MaterialTheme.colorScheme
        val density = LocalLinkpointLook.current.densityTokens
        val hostUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        val adaptiveTwoColumn = LocalAdaptiveDialogSpec.current.twoColumn
        val controlsScrollState = rememberScrollState()
        val stackedScrollState = rememberScrollState()
        BoxWithConstraints(
            modifier = if (hostUnifiedScroll) {
                Modifier.fillMaxWidth()
            } else {
                Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
            },
        ) {
            val availableMaxHeight = maxHeight
            val useUnifiedScroll = !hostUnifiedScroll && constraints.hasBoundedHeight && availableMaxHeight < COMPACT_HEIGHT_MIN_DP.dp
            val twoColumn = adaptiveTwoColumn && !hostUnifiedScroll && !useUnifiedScroll
            MovableTwoPaneContainer(
                useTwoPane = twoColumn,
                layoutKey = Triple(twoColumn, hostUnifiedScroll, useUnifiedScroll),
                modifier = Modifier.testTag("local_texture_picker_sheet"),
                twoPaneModifier = Modifier.fillMaxWidth(),
                stackedModifier = if (useUnifiedScroll) {
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(stackedScrollState)
                } else {
                    Modifier.fillMaxWidth()
                },
                primaryTwoPaneModifier = {
                    Modifier
                        .weight(0.85f)
                        .verticalScroll(controlsScrollState)
                },
                secondaryTwoPaneModifier = {
                    Modifier.weight(1.15f)
                },
                primaryStackedModifier = { Modifier.fillMaxWidth() },
                secondaryStackedModifier = {
                    if (useUnifiedScroll || hostUnifiedScroll) {
                        Modifier.fillMaxWidth()
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                    }
                },
                horizontalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                primaryContent = { paneModifier ->
                    LocalTexturePickerControlsPane(
                        modifier = paneModifier,
                        isImporting = isImporting,
                        cameraCaptureFocusRequester = cameraCaptureFocusRequester,
                        statusError = statusError,
                        statusNotice = statusNotice,
                        pendingRemoval = pendingRemoval,
                        onPickPhoto = {
                            if (isImporting) return@LocalTexturePickerControlsPane
                            statusNotice = null
                            val _ = photoPicker.safeLaunch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            ) {
                                statusError = ctx.getString(ViewerResourceBridge.stringResByName("picker_photo_unavailable", "No photo picker app is available on this device."))
                            }
                        },
                        onCaptureCamera = {
                            if (isImporting) return@LocalTexturePickerControlsPane
                            statusError = null
                            statusNotice = null
                            if (!hasCameraHardware(ctx)) {
                                statusError = ctx.getString(ViewerResourceBridge.stringResByName("upload_camera_unavailable", "Camera preview unavailable on this device."))
                            } else {
                                cameraPermissionRequester.request()
                            }
                        },
                        onOpenSketchpad = {
                            if (isImporting) return@LocalTexturePickerControlsPane
                            statusError = null
                            statusNotice = null
                            sketchpadInitialEntryId = null
                            showSketchpadDialog = true
                        },
                        onUndoPendingRemoval = { undoPendingRemoval() },
                    )
                },
                secondaryContent = { paneModifier ->
                    Column(
                        modifier = paneModifier.testTag("local_texture_picker_previews_pane"),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        if (visibleEntries.isEmpty()) {
                            Text(
                                text = stringResource(BuildStudioR.string.world_build_studio_local_texture_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                                    .linkpointPoliteStatus()
                                    .testTag("local_texture_picker_empty"),
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (twoColumn || useUnifiedScroll || hostUnifiedScroll) {
                                            Modifier
                                        } else {
                                            Modifier.weight(1f, fill = false)
                                        },
                                    )
                                    .viewportBoundedHeightIn(
                                        availableMaxHeight = availableMaxHeight,
                                        maxHeight = if (twoColumn) 520.dp else 380.dp,
                                    ),
                                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                            ) {
                                items(visibleEntries.reversed(), key = { it.id }) { entry ->
                                    LocalTextureEntryRow(
                                        entry = entry,
                                        textureStore = textureStore,
                                        onApply = {
                                            applyAndMaybeDismiss(entry)
                                        },
                                        onEditSketch = if (dependencies.sketchpadSupport != null) {
                                            {
                                                statusError = null
                                                statusNotice = null
                                                sketchpadInitialEntryId = entry.id
                                                showSketchpadDialog = true
                                            }
                                        } else {
                                            null
                                        },
                                        onUpload = if (onPromoteToUpload != null) {
                                            {
                                                flushPendingRemoval()
                                                onDismiss()
                                                onPromoteToUpload(entry.id)
                                            }
                                        } else {
                                            null
                                        },
                                        onRemove = {
                                            scheduleRemoval(entry)
                                            statusError = null
                                            statusNotice = ctx.getString(
                                                ViewerResourceBridge.stringResByName("world_build_studio_local_texture_removed_status", "Removed Local Texture \"%1\$s\"."),
                                                entry.displayName,
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
            )
        }
    }

    if (showCameraDialog) {
        CameraTextureCaptureDialog(
            maxDimension = textureStore.maxDimension,
            memoryTrimEvents = dependencies.memoryTrimEvents,
            onCaptured = { bitmap, suggestedName ->
                showCameraDialog = false
                if (isImporting) {
                    if (!bitmap.isRecycled) bitmap.recycle()
                    return@CameraTextureCaptureDialog
                }
                statusError = null
                statusNotice = null
                isImporting = true
                scope.launch {
                    val registered = try {
                        withContext(Dispatchers.IO) {
                            runCatching {
                                LocalTextureBitmapHelper.registerBitmap(
                                    registry = textureStore,
                                    bitmap = bitmap,
                                    displayName = suggestedName.substringBeforeLast('.'),
                                )
                            }.getOrNull()
                        }
                    } finally {
                        if (!bitmap.isRecycled) bitmap.recycle()
                        isImporting = false
                    }
                    if (registered != null) {
                        val (entry, evicted) = registered
                        onEvictLocalTextureIds(evicted)
                        applyAndMaybeDismiss(entry)
                    } else {
                        statusError = ctx.getString(ViewerResourceBridge.stringResByName("world_build_studio_local_texture_load_failed", "Could not load selected image as a Local Texture."))
                    }
                }
            },
            onDismiss = { showCameraDialog = false },
            restoreFocusRequester = cameraCaptureFocusRequester,
        )
    }

    val sketchpadSupport = dependencies.sketchpadSupport
    if (showSketchpadDialog && sketchpadSupport != null) {
        val defaultName = remember(sketchpadInitialEntryId) {
            val existingName = sketchpadInitialEntryId?.let { textureStore.get(it)?.displayName }
            if (existingName != null) {
                existingName
            } else {
                "sketch_${System.currentTimeMillis() / 1000L}"
            }
        }
        LocalTextureSketchpadDialog(
            textureStore = sketchpadSupport.textureStore,
            deviceTier = sketchpadSupport.deviceTier,
            displayName = defaultName,
            initialUvOverlay = SecondLifeUvOverlay.NONE,
            initialLocalTextureId = sketchpadInitialEntryId,
            onBoundLocalTexture = { entry ->
                val _ = onApplyLocalTexture(entry)
            },
            onPromoteToUpload = onPromoteToUpload?.let { promote ->
                { id ->
                    showSketchpadDialog = false
                    flushPendingRemoval()
                    onDismiss()
                    promote(id)
                }
            },
            onDismiss = { showSketchpadDialog = false },
            memoryTrimEvents = sketchpadSupport.memoryTrimEvents,
            onEvictLocalTextureIds = sketchpadSupport.onEvictLocalTextureIds,
            hotReloadLocalTexture = sketchpadSupport.onHotReloadLocalTexture,
        )
    }
}

@Composable
private fun LocalTexturePickerControlsPane(
    modifier: Modifier,
    isImporting: Boolean,
    cameraCaptureFocusRequester: FocusRequester,
    statusError: String?,
    statusNotice: String?,
    pendingRemoval: LocalTextureEntry?,
    onPickPhoto: () -> Unit,
    onCaptureCamera: () -> Unit,
    onOpenSketchpad: () -> Unit,
    onUndoPendingRemoval: () -> Unit,
) {
    val contentCs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = modifier.testTag("local_texture_picker_controls_pane"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        Text(
            text = stringResource(BuildStudioR.string.world_build_studio_local_texture_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = contentCs.onSurfaceVariant,
        )

        ThemedFlowActionRow(
            horizontalSpacing = density.listSpacing,
            verticalSpacing = 6.dp,
        ) {
            ThemedButton(
                enabled = !isImporting,
                onClick = onPickPhoto,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("local_texture_pick_photo_btn"),
            ) {
                Icon(LinkpointIcons.Media.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(BuildStudioR.string.world_build_studio_local_texture_pick_photo))
            }
            ThemedButton(
                enabled = !isImporting,
                onClick = onCaptureCamera,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .focusRequester(cameraCaptureFocusRequester)
                    .testTag("local_texture_capture_camera_btn"),
            ) {
                Icon(LinkpointIcons.Media.CameraSnapshot, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(BuildStudioR.string.world_build_studio_local_texture_capture_camera))
            }
            ThemedButton(
                enabled = !isImporting,
                onClick = onOpenSketchpad,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("local_texture_sketchpad_btn"),
                // ui-audio-quiet: opens sketchpad dialog which emits DRAWER_OPEN
                playInteractionSound = false,
            ) {
                Icon(LinkpointIcons.Action.Brush, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(BuildStudioR.string.world_build_studio_local_texture_sketchpad))
            }
        }

        if (isImporting) {
            LinkpointLoadingState(
                layout = LinkpointLoadingLayout.Inline,
                label = stringResource(BuildStudioR.string.world_build_studio_local_texture_importing),
                modifier = Modifier.fillMaxWidth().testTag("local_texture_import_progress"),
            )
        }

        statusError?.let { err ->
            Text(
                text = err,
                color = contentCs.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .linkpointAssertiveAlert()
                    .testTag("local_texture_picker_error"),
            )
        }

        statusNotice?.let { notice ->
            Text(
                text = notice,
                color = contentCs.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .linkpointPoliteStatus()
                    .testTag("local_texture_picker_status"),
            )
        }

        pendingRemoval?.let { removedEntry ->
            ThemedInlineStatusBanner(
                message = stringResource(
                    BuildStudioR.string.world_build_studio_local_texture_removed_pending,
                    removedEntry.displayName,
                ),
                tone = StatusBadgeTone.NEUTRAL,
                icon = null,
                liveRegionMode = null,
                modifier = Modifier.testTag("local_texture_undo_banner"),
                trailingAction = {
                    ThemedButton(
                        onClick = onUndoPendingRemoval,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("local_texture_undo_btn"),
                    ) {
                        Text(text = stringResource(BuildStudioR.string.world_build_studio_local_texture_undo))
                    }
                },
            )
        }
    }
}

@Composable
private fun LocalTextureEntryRow(
    entry: LocalTextureEntry,
    textureStore: LocalTextureStore,
    onApply: () -> Unit,
    onEditSketch: (() -> Unit)?,
    onUpload: (() -> Unit)?,
    onRemove: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val thumbSizePx = with(LocalDensity.current) { 44.dp.roundToPx().coerceAtLeast(1) }
    val thumb by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = entry.id,
        key2 = entry.contentVersion,
        key3 = thumbSizePx,
    ) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                LocalTextureBitmapHelper.createThumbnailBitmap(entry, thumbSizePx, textureStore)?.asImageBitmap()
            }.getOrNull()
        }
    }
    ThemedSurface(
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainerHigh,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth().testTag("local_texture_entry_${entry.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().padding(
                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                    look = LocalLinkpointLook.current,
                    defaultHorizontal = density.cardPadding,
                ),
                vertical = density.cardPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(LocalLinkpointLook.current.badgeShape)
                        .background(contentCs.surfaceContainerHighest)
                        .testTag("local_texture_thumb_${entry.id}"),
                    contentAlignment = Alignment.Center,
                ) {
                    val decodedThumb = thumb
                    if (decodedThumb != null) {
                        Image(
                            bitmap = decodedThumb,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "${entry.width}×${entry.height} · ${stringResource(BuildStudioR.string.world_build_studio_local_texture_badge)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            ThemedFlowActionRow(
                horizontalSpacing = density.listSpacing,
                verticalSpacing = 6.dp,
            ) {
                ThemedEntityActionButton(
                    actionLabel = viewerStringResource("world_build_studio_local_texture_apply", "Apply"),
                    entityName = entry.displayName,
                    onClick = onApply,
                    style = EntityActionButtonStyle.OUTLINED,
                    modifier = Modifier.testTag("local_texture_apply_btn"),
                )
                if (onEditSketch != null) {
                    ThemedEntityIconButton(
                        icon = LinkpointIcons.Action.Edit,
                        actionLabel = stringResource(BuildStudioR.string.world_build_studio_local_texture_edit_sketch),
                        entityName = entry.displayName,
                        onClick = onEditSketch,
                        tint = contentCs.secondary,
                        modifier = Modifier.testTag("local_texture_edit_sketch_btn"),
                    )
                }
                if (onUpload != null) {
                    ThemedEntityIconButton(
                        icon = LinkpointIcons.System.CloudUpload,
                        actionLabel = viewerStringResource("world_build_studio_local_texture_upload", "Upload Texture"),
                        entityName = entry.displayName,
                        onClick = onUpload,
                        tint = contentCs.primary,
                        modifier = Modifier.testTag("local_texture_upload_btn"),
                    )
                }
                ThemedEntityIconButton(
                    icon = LinkpointIcons.Action.DeleteOutline,
                    actionLabel = viewerStringResource("world_build_studio_local_texture_remove", "Remove"),
                    entityName = entry.displayName,
                    onClick = onRemove,
                    tint = contentCs.error,
                    modifier = Modifier.testTag("local_texture_remove_btn"),
                )
            }
        }
    }
}
