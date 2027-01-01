package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.view.MotionEvent
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.LocalTextureStore
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.ConfirmDiscardChangesDialog
import app.linkpoint.viewer.ui.components.LocalAdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.edgeDragGestureExclusion
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.themedAudioSelectable
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.viewportBoundedAspectRatio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import android.graphics.Color as AndroidColor
import app.linkpoint.feature.buildstudio.R as BuildStudioR

private const val SKETCHPAD_MIN_SCALE = 0.75f
private const val SKETCHPAD_MAX_SCALE = 6f
private const val SKETCHPAD_ZOOM_STEP = 0.5f
private const val SKETCHPAD_SCALE_EPSILON = 0.001f
private const val SKETCHPAD_CANVAS_COMPACT_HEIGHT_FRACTION = 0.50f
private const val SKETCHPAD_KEYPAD_CURSOR_STEP = 0.05f
private const val SKETCHPAD_KEYPAD_PAN_STEP_FRACTION = 0.15f
private const val SKETCHPAD_KEYPAD_MIN_PAN_STEP_PX = 24f

private data class SketchpadSwatch(
    val argb: Int,
    @param:StringRes val nameRes: Int,
)

private val SKETCHPAD_SWATCHES: List<SketchpadSwatch> = listOf(
    SketchpadSwatch(0xFF1A1A1A.toInt(), ViewerResourceBridge.stringResByName("sketchpad_color_jet_black", "Jet black")),
    SketchpadSwatch(0xFFFFFFFF.toInt(), ViewerResourceBridge.stringResByName("sketchpad_color_pure_white", "Pure white")),
    SketchpadSwatch(0xFFE63946.toInt(), ViewerResourceBridge.stringResByName("sketchpad_color_crimson_red", "Crimson red")),
    SketchpadSwatch(0xFFF4A261.toInt(), ViewerResourceBridge.stringResByName("sketchpad_color_warm_terracotta", "Warm terracotta")),
    SketchpadSwatch(0xFFE9C46A.toInt(), ViewerResourceBridge.stringResByName("sketchpad_color_gold", "Gold")),
    SketchpadSwatch(0xFF2A9D8F.toInt(), ViewerResourceBridge.stringResByName("sketchpad_color_teal", "Teal")),
    SketchpadSwatch(0xFF3A86FF.toInt(), ViewerResourceBridge.stringResByName("sketchpad_color_cobalt_blue", "Cobalt blue")),
    SketchpadSwatch(0xFF8338EC.toInt(), ViewerResourceBridge.stringResByName("sketchpad_color_violet", "Violet")),
    SketchpadSwatch(0xFFFF66B3.toInt(), ViewerResourceBridge.stringResByName("sketchpad_color_rose_pink", "Rose pink")),
    SketchpadSwatch(0xFF8D5524.toInt(), ViewerResourceBridge.stringResByName("sketchpad_color_bronze_brown", "Bronze brown")),
)

/**
 * Compute the default power-of-two sketchpad canvas resolution bounded by [maxDimension].
 * Constrained devices (`maxDimension == 256`) stay at 256 px; standard/high-end devices
 * default to 512 px (capped at `maxDimension`, never exceeding [LocalTextureRegistry.MAX_DIMENSION]).
 */
fun resolveSketchpadCanvasDimension(maxDimension: Int): Int {
    val capped = maxDimension.coerceIn(64, LocalTextureRegistry.MAX_DIMENSION)
    val preferred = minOf(512, capped)
    var pot = 64
    while (pot * 2 <= preferred) {
        pot *= 2
    }
    return pot
}

/**
 * In-viewer pressure- and tilt-sensitive 2D UV sketchpad dialog with:
 * - Android `MotionEvent` `AXIS_PRESSURE`, `AXIS_TILT`, `AXIS_ORIENTATION`, `TOOL_TYPE_ERASER`,
 *   and `BUTTON_STYLUS_PRIMARY` support plus palm rejection for finger touches.
 * - Toggleable Second Life classic UV wireframe overlays (Head, Upper Body, Lower Body).
 * - Transparent alpha canvas with checkerboard backdrop, brush size/opacity/color controls,
 *   eraser, bounded undo/redo history, and pan/zoom gestures.
 * - Throttled in-place GPU hot-reload via [ViewerHost.hotReloadLocalTexture] without minting
 *   duplicate synthetic UUIDs.
 * - One-tap Promote to Upload Studio via [onPromoteToUpload].
 */
@Composable
fun LocalTextureSketchpadDialog(
    host: ViewerHost,
    displayName: String,
    initialUvOverlay: SecondLifeUvOverlay = SecondLifeUvOverlay.NONE,
    initialLocalTextureId: UUID? = null,
    targetSubtitle: String? = null,
    onBoundLocalTexture: (LocalTextureEntry) -> Unit,
    onPromoteToUpload: ((UUID) -> Unit)?,
    onDismiss: () -> Unit,
    extractRgbaBottomUp: (Bitmap, Int) -> LocalTextureBitmapHelper.ExtractedRgbaBuffer = { bitmap, maxDim ->
        LocalTextureBitmapHelper.extractRgbaBottomUp(bitmap = bitmap, maxDimension = maxDim)
    },
    registerLocalTexture: (
        displayName: String,
        width: Int,
        height: Int,
        rgbaBottomUp: ByteArray,
        hasAlpha: Boolean,
        pngBytes: ByteArray,
    ) -> Pair<LocalTextureEntry, List<UUID>> = { name, width, height, rgba, hasAlpha, png ->
        host.session.localTextures.register(
            displayName = name,
            width = width,
            height = height,
            rgbaBottomUp = rgba,
            hasAlpha = hasAlpha,
            pngBytes = png,
        )
    },
    hotReloadLocalTexture: (
        localTextureId: UUID,
        width: Int,
        height: Int,
        rgbaBottomUp: ByteArray,
        hasAlpha: Boolean,
        pngBytes: ByteArray,
    ) -> LocalTextureEntry? = { id, width, height, rgba, hasAlpha, png ->
        host.hotReloadLocalTexture(
            localTextureId = id,
            width = width,
            height = height,
            rgbaBottomUp = rgba,
            hasAlpha = hasAlpha,
            pngBytes = png,
        )
    },
    strokeEngine: StylusStrokeEngine = remember { StylusStrokeEngine(host.deviceTier) },
    hotReloadThrottler: LocalTextureHotReloadThrottler = remember { LocalTextureHotReloadThrottler() },
    copySnapshot: (Bitmap) -> Bitmap? = { bitmap -> bitmap.copy(Bitmap.Config.ARGB_8888, false) },
) {
    LocalTextureSketchpadDialog(
        textureStore = host.session.localTextures,
        deviceTier = host.deviceTier,
        displayName = displayName,
        initialUvOverlay = initialUvOverlay,
        initialLocalTextureId = initialLocalTextureId,
        targetSubtitle = targetSubtitle,
        onBoundLocalTexture = onBoundLocalTexture,
        onPromoteToUpload = onPromoteToUpload,
        onDismiss = onDismiss,
        memoryTrimEvents = host.creativeToolTrimEvent,
        onEvictLocalTextureIds = host::evictLocalTextureIds,
        extractRgbaBottomUp = extractRgbaBottomUp,
        registerLocalTexture = registerLocalTexture,
        hotReloadLocalTexture = hotReloadLocalTexture,
        strokeEngine = strokeEngine,
        hotReloadThrottler = hotReloadThrottler,
        copySnapshot = copySnapshot,
    )
}

@Composable
fun LocalTextureSketchpadDialog(
    textureStore: LocalTextureStore,
    deviceTier: DeviceTier,
    displayName: String,
    initialUvOverlay: SecondLifeUvOverlay = SecondLifeUvOverlay.NONE,
    initialLocalTextureId: UUID? = null,
    targetSubtitle: String? = null,
    onBoundLocalTexture: (LocalTextureEntry) -> Unit,
    onPromoteToUpload: ((UUID) -> Unit)?,
    onDismiss: () -> Unit,
    memoryTrimEvents: StateFlow<ViewerHost.MemoryTrimEvent>? = null,
    onEvictLocalTextureIds: (Collection<UUID>) -> Unit = {},
    extractRgbaBottomUp: (Bitmap, Int) -> LocalTextureBitmapHelper.ExtractedRgbaBuffer = { bitmap, maxDim ->
        LocalTextureBitmapHelper.extractRgbaBottomUp(bitmap = bitmap, maxDimension = maxDim)
    },
    registerLocalTexture: (
        displayName: String,
        width: Int,
        height: Int,
        rgbaBottomUp: ByteArray,
        hasAlpha: Boolean,
        pngBytes: ByteArray,
    ) -> Pair<LocalTextureEntry, List<UUID>> = { name, width, height, rgba, hasAlpha, png ->
        textureStore.register(
            displayName = name,
            width = width,
            height = height,
            rgbaBottomUp = rgba,
            hasAlpha = hasAlpha,
            pngBytes = png,
        )
    },
    hotReloadLocalTexture: (
        (
            localTextureId: UUID,
            width: Int,
            height: Int,
            rgbaBottomUp: ByteArray,
            hasAlpha: Boolean,
            pngBytes: ByteArray,
        ) -> LocalTextureEntry?
    )? = null,
    strokeEngine: StylusStrokeEngine = remember(deviceTier) { StylusStrokeEngine(deviceTier) },
    hotReloadThrottler: LocalTextureHotReloadThrottler = remember { LocalTextureHotReloadThrottler() },
    copySnapshot: (Bitmap) -> Bitmap? = { bitmap -> bitmap.copy(Bitmap.Config.ARGB_8888, false) },
) {
    val scope = rememberCoroutineScope()
    val reloadErrorMessage = stringResource(BuildStudioR.string.sketchpad_reload_error)
    val maxTierDim = textureStore.maxDimension
    val canvasDim = remember(maxTierDim) { resolveSketchpadCanvasDimension(maxTierDim) }

    val initialBaseBitmap = remember(initialLocalTextureId, canvasDim, textureStore) {
        val existing = initialLocalTextureId?.let { textureStore.get(it) }
        val decoded = existing?.let { LocalTextureBitmapHelper.createMutableBitmapFromTextureData(it.textureData) }
        if (decoded != null && (decoded.width != canvasDim || decoded.height != canvasDim)) {
            val scaled = LocalTextureBitmapHelper.scaleToPowerOfTwo(decoded, maxDimension = canvasDim)
            if (!decoded.isRecycled && scaled !== decoded) decoded.recycle()
            scaled
        } else {
            decoded
        }
    }

    val workingBitmap = remember(canvasDim) {
        createBitmap(canvasDim, canvasDim, Bitmap.Config.ARGB_8888).also { bmp ->
            bmp.eraseColor(AndroidColor.TRANSPARENT)
            if (initialBaseBitmap != null && !initialBaseBitmap.isRecycled) {
                android.graphics.Canvas(bmp).drawBitmap(initialBaseBitmap, 0f, 0f, null)
            }
        }
    }

    val state = remember(workingBitmap, initialBaseBitmap, strokeEngine, hotReloadThrottler) {
        SketchpadState(
            canvasDim = canvasDim,
            maxTierDim = maxTierDim,
            displayName = displayName,
            initialUvOverlay = initialUvOverlay,
            initialLocalTextureId = initialLocalTextureId,
            initialBaseBitmap = initialBaseBitmap,
            workingBitmap = workingBitmap,
            textureStore = textureStore,
            strokeEngine = strokeEngine,
            hotReloadThrottler = hotReloadThrottler,
            scope = scope,
            reloadErrorMessage = reloadErrorMessage,
            onBoundLocalTexture = onBoundLocalTexture,
            onEvictLocalTextureIds = onEvictLocalTextureIds,
            extractRgbaBottomUp = extractRgbaBottomUp,
            registerLocalTexture = registerLocalTexture,
            hotReloadLocalTexture = hotReloadLocalTexture,
            copySnapshot = copySnapshot,
        )
    }

    LaunchedEffect(memoryTrimEvents, strokeEngine, hotReloadThrottler) {
        memoryTrimEvents?.drop(1)?.collect { event ->
            strokeEngine.trimMemory(aggressive = event.tier.isAggressive)
            val raisedInterval = if (event.tier.isAggressive) {
                LocalTextureHotReloadThrottler.AGGRESSIVE_MEMORY_PRESSURE_MIN_INTERVAL_MS
            } else {
                LocalTextureHotReloadThrottler.MEMORY_PRESSURE_MIN_INTERVAL_MS
            }
            hotReloadThrottler.setMinIntervalMs(
                maxOf(hotReloadThrottler.currentMinIntervalMs, raisedInterval),
            )
            state.syncHistoryFlags()
        }
    }

    // Register & bind initial local texture immediately on open so live 3D preview is active.
    LaunchedEffect(Unit) {
        state.initializeLiveTexture()
    }

    DisposableEffect(workingBitmap, initialBaseBitmap) {
        onDispose {
            if (!workingBitmap.isRecycled) workingBitmap.recycle()
            if (initialBaseBitmap != null && !initialBaseBitmap.isRecycled) initialBaseBitmap.recycle()
        }
    }

    LaunchedEffect(
        state.pendingFinish,
        state.activeFlushCount,
        state.reloadError,
        state.activeLocalTextureId,
        state.canvasRevision,
    ) {
        val action = state.pendingFinish ?: return@LaunchedEffect
        when (
            resolveSketchpadFinishStep(
                activeFlush = state.activeFlushCount > 0 || state.reloadMutex.isLocked,
                dirty = hotReloadThrottler.shouldFlushOnStrokeEnd(),
                failed = state.reloadError != null,
            )
        ) {
            SketchpadFinishStep.WAIT -> Unit

            SketchpadFinishStep.FLUSH -> state.scheduleHotReload(forceImmediate = true)

            SketchpadFinishStep.FAILED -> {
                state.pendingFinish = null
                if (action == SketchpadFinishAction.CLOSE) state.showDiscardConfirmation = true
            }

            SketchpadFinishStep.COMPLETE -> {
                state.pendingFinish = null
                when (action) {
                    SketchpadFinishAction.CLOSE -> onDismiss()

                    SketchpadFinishAction.PROMOTE -> {
                        val targetId = state.activeLocalTextureId
                        if (targetId != null && onPromoteToUpload != null) {
                            onPromoteToUpload(targetId)
                        }
                    }
                }
            }
        }
    }

    val densityTokens = LocalLinkpointLook.current.densityTokens
    val canPromote = state.activeLocalTextureId != null && !state.isFlushing && state.pendingFinish == null

    ThemedDialog(
        title = stringResource(BuildStudioR.string.sketchpad_title),
        onDismissRequest = { state.requestFinish(SketchpadFinishAction.CLOSE) },
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
        dismissButton = {
            ThemedButton(
                enabled = state.pendingFinish == null,
                onClick = { state.requestFinish(SketchpadFinishAction.CLOSE) },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("sketchpad_close_btn"),
            ) {
                Text(viewerStringResource("world_build_studio_close", "Close"))
            }
        },
        confirmButton = {
            if (onPromoteToUpload != null) {
                ThemedButton(
                    enabled = canPromote,
                    onClick = { state.requestFinish(SketchpadFinishAction.PROMOTE) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sketchpad_promote_btn"),
                ) {
                    Icon(LinkpointIcons.System.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
                    Text(stringResource(BuildStudioR.string.sketchpad_promote_action))
                }
            }
        },
    ) {
        val twoColumn = LocalAdaptiveDialogSpec.current.twoColumn
        val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        val previewScrollState = rememberScrollState()
        val controlsScrollState = rememberScrollState()
        val singleColumnScrollState = rememberScrollState()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("sketchpad_dialog_root"),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            SketchpadStatusBanners(
                targetSubtitle = targetSubtitle,
                canvasDim = canvasDim,
                maxTierDim = maxTierDim,
                showClearUndoBanner = state.showClearUndoBanner,
                canUndo = state.canUndo,
                reloadError = state.reloadError,
                isFlushing = state.isFlushing,
                pendingFinish = state.pendingFinish,
                onPerformUndo = state::performUndo,
                onRetryReload = state::retryReload,
            )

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
                        .weight(1f, fill = false)
                        .verticalScroll(singleColumnScrollState)
                },
                primaryTwoPaneModifier = {
                    Modifier
                        .weight(1f)
                        .verticalScroll(previewScrollState)
                },
                secondaryTwoPaneModifier = {
                    Modifier
                        .weight(1f)
                        .verticalScroll(controlsScrollState)
                },
                horizontalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                primaryContent = { paneModifier ->
                    Column(
                        modifier = paneModifier.testTag("sketchpad_preview_pane"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        SketchpadToolbarAndUvOverlay(
                            viewScale = state.viewScale,
                            isEraser = state.isEraser,
                            isKeypadPanMode = state.isKeypadPanMode,
                            canUndo = state.canUndo,
                            canRedo = state.canRedo,
                            canClear = state.canClear,
                            pendingFinish = state.pendingFinish,
                            uvOverlay = state.uvOverlay,
                            onToggleEraser = { state.isEraser = !state.isEraser },
                            onToggleKeypadPanMode = {
                                if (!state.isKeypadPanMode && state.isKeypadPenDown) {
                                    state.finalizeKeypadStroke()
                                }
                                state.isKeypadPanMode = !state.isKeypadPanMode
                            },
                            onUndo = state::performUndo,
                            onRedo = state::performRedo,
                            onClear = state::clearCanvas,
                            onZoomOut = state::zoomOut,
                            onZoomIn = state::zoomIn,
                            onResetView = state::resetView,
                            onSelectUvOverlay = { state.uvOverlay = it },
                        )

                        SketchpadDrawingCanvas(
                            state = state,
                            canvasInteractive = state.pendingFinish == null && !state.showDiscardConfirmation,
                        )
                    }
                },
                secondaryContent = { paneModifier ->
                    SketchpadControlsPane(
                        modifier = paneModifier,
                        selectedColorArgb = state.selectedColorArgb,
                        isEraser = state.isEraser,
                        brushRadiusPx = state.brushRadiusPx,
                        brushOpacity = state.brushOpacity,
                        stylusModeActive = state.stylusModeActive,
                        hotReloadCount = state.hotReloadCount,
                        onSelectColor = { argb ->
                            state.selectedColorArgb = argb
                            state.isEraser = false
                        },
                        onBrushRadiusChange = { state.brushRadiusPx = it },
                        onBrushOpacityChange = { state.brushOpacity = it },
                    )
                },
            )
        }
    }
    if (state.showDiscardConfirmation) {
        ConfirmDiscardChangesDialog(
            onDiscard = {
                state.showDiscardConfirmation = false
                onDismiss()
            },
            onKeepEditing = { state.showDiscardConfirmation = false },
        )
    }
}

private class SketchpadState(
    val canvasDim: Int,
    val maxTierDim: Int,
    private val displayName: String,
    initialUvOverlay: SecondLifeUvOverlay,
    initialLocalTextureId: UUID?,
    private val initialBaseBitmap: Bitmap?,
    val workingBitmap: Bitmap,
    private val textureStore: LocalTextureStore,
    val strokeEngine: StylusStrokeEngine,
    val hotReloadThrottler: LocalTextureHotReloadThrottler,
    private val scope: CoroutineScope,
    private val reloadErrorMessage: String,
    private val onBoundLocalTexture: (LocalTextureEntry) -> Unit,
    private val onEvictLocalTextureIds: (Collection<UUID>) -> Unit,
    private val extractRgbaBottomUp: (Bitmap, Int) -> LocalTextureBitmapHelper.ExtractedRgbaBuffer,
    private val registerLocalTexture: (
        displayName: String,
        width: Int,
        height: Int,
        rgbaBottomUp: ByteArray,
        hasAlpha: Boolean,
        pngBytes: ByteArray,
    ) -> Pair<LocalTextureEntry, List<UUID>>,
    private val hotReloadLocalTexture: (
        (
            localTextureId: UUID,
            width: Int,
            height: Int,
            rgbaBottomUp: ByteArray,
            hasAlpha: Boolean,
            pngBytes: ByteArray,
        ) -> LocalTextureEntry?
    )?,
    private val copySnapshot: (Bitmap) -> Bitmap?,
) {
    val reloadMutex = Mutex()

    var activeLocalTextureId by mutableStateOf(initialLocalTextureId)
    var canvasRevision by mutableLongStateOf(0L)
    var hotReloadCount by mutableIntStateOf(0)
    var activeFlushCount by mutableIntStateOf(0)
    val isFlushing: Boolean get() = activeFlushCount > 0
    var pendingHotReload by mutableStateOf(false)
    var pendingHotReloadForceImmediate by mutableStateOf(false)
    var pendingFinish by mutableStateOf<SketchpadFinishAction?>(null)
    var showDiscardConfirmation by mutableStateOf(false)
    var reloadError by mutableStateOf<String?>(null)

    var selectedColorArgb by mutableIntStateOf(SKETCHPAD_SWATCHES.first().argb)
    var brushRadiusPx by mutableFloatStateOf((canvasDim / 48f).coerceIn(3f, 24f))
    var brushOpacity by mutableFloatStateOf(1f)
    var isEraser by mutableStateOf(false)
    var uvOverlay by mutableStateOf(initialUvOverlay)
    var canUndo by mutableStateOf(false)
    var canRedo by mutableStateOf(false)
    var canClear by mutableStateOf(false)
    var showClearUndoBanner by mutableStateOf(false)
    var stylusModeActive by mutableStateOf(false)

    // Pan/zoom viewport transform state
    var viewScale by mutableFloatStateOf(1f)
    var panX by mutableFloatStateOf(0f)
    var panY by mutableFloatStateOf(0f)
    var canvasBoxSize by mutableStateOf(IntSize(1, 1))

    // Active pan/pinch gesture tracking
    var isPanning by mutableStateOf(false)
    var lastPanFocusX by mutableFloatStateOf(0f)
    var lastPanFocusY by mutableFloatStateOf(0f)
    var lastPinchSpan by mutableFloatStateOf(0f)

    // Hardware keypad / D-pad capture state
    var isCanvasFocused by mutableStateOf(false)
    var isCanvasCaptured by mutableStateOf(false)
    var isKeypadPanMode by mutableStateOf(false)
    var isKeypadPenDown by mutableStateOf(false)
    var cursorNormX by mutableFloatStateOf(0.5f)
    var cursorNormY by mutableFloatStateOf(0.5f)

    fun currentBrushConfig(): SketchBrushConfig = SketchBrushConfig(
        colorArgb = selectedColorArgb,
        baseRadiusPx = brushRadiusPx,
        baseOpacity = brushOpacity,
        isEraser = isEraser,
    )

    fun syncHistoryFlags() {
        canUndo = strokeEngine.canUndo
        canRedo = strokeEngine.canRedo
        canClear = strokeEngine.hasCommittedStrokes
        stylusModeActive = strokeEngine.stylusDetected
    }

    fun rerasterizeCanvas() {
        if (!workingBitmap.isRecycled) {
            strokeEngine.rasterizeTo(workingBitmap, initialBaseBitmap)
            canvasRevision += 1L
        }
    }

    fun scheduleHotReload(forceImmediate: Boolean) {
        if (workingBitmap.isRecycled) return
        if (!forceImmediate && !hotReloadThrottler.shouldFlushMidStroke()) return
        if (forceImmediate && !hotReloadThrottler.shouldFlushOnStrokeEnd() && activeLocalTextureId != null) return
        if (activeFlushCount > 0 || reloadMutex.isLocked) {
            pendingHotReload = true
            if (forceImmediate) pendingHotReloadForceImmediate = true
            return
        }
        val snapshot = try {
            copySnapshot(workingBitmap)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
        if (snapshot == null) {
            hotReloadThrottler.recordFlushFailed()
            reloadError = reloadErrorMessage
            return
        }
        hotReloadThrottler.recordFlushed()
        activeFlushCount += 1
        scope.launch {
            try {
                flushSketchpadSnapshot(
                    snapshot = snapshot,
                    reloadMutex = reloadMutex,
                    currentId = activeLocalTextureId,
                    maxTierDim = maxTierDim,
                    displayName = displayName,
                    textureStore = textureStore,
                    extractRgbaBottomUp = extractRgbaBottomUp,
                    registerLocalTexture = registerLocalTexture,
                    hotReloadLocalTexture = hotReloadLocalTexture,
                    onEvictLocalTextureIds = onEvictLocalTextureIds,
                    onBoundLocalTexture = onBoundLocalTexture,
                    onActiveTextureIdChanged = { activeLocalTextureId = it },
                    onHotReloadSucceeded = { hotReloadCount += 1 },
                    onClearError = { reloadError = null },
                    onFlushFailed = {
                        hotReloadThrottler.recordFlushFailed()
                        reloadError = reloadErrorMessage
                    },
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: OutOfMemoryError) {
                hotReloadThrottler.recordFlushFailed()
                reloadError = reloadErrorMessage
            } catch (_: Exception) {
                hotReloadThrottler.recordFlushFailed()
                reloadError = reloadErrorMessage
            } finally {
                if (!snapshot.isRecycled) snapshot.recycle()
                activeFlushCount = (activeFlushCount - 1).coerceAtLeast(0)
                if (pendingHotReload && !workingBitmap.isRecycled) {
                    val shouldForce = pendingHotReloadForceImmediate
                    pendingHotReload = false
                    pendingHotReloadForceImmediate = false
                    scheduleHotReload(forceImmediate = shouldForce)
                }
            }
        }
    }

    suspend fun initializeLiveTexture() {
        val currentId = activeLocalTextureId
        if (currentId == null) {
            if (initialBaseBitmap == null) {
                activeFlushCount += 1
                try {
                    reloadMutex.withLock {
                        if (activeLocalTextureId == null) {
                            val (entry, evicted) = withContext(Dispatchers.Default) {
                                val blankRgba = ByteArray(canvasDim * canvasDim * 4)
                                registerLocalTexture(
                                    displayName,
                                    canvasDim,
                                    canvasDim,
                                    blankRgba,
                                    true,
                                    ByteArray(0),
                                )
                            }
                            onEvictLocalTextureIds(evicted)
                            activeLocalTextureId = entry.id
                            reloadError = null
                            onBoundLocalTexture(entry)
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: OutOfMemoryError) {
                    hotReloadThrottler.recordFlushFailed()
                    reloadError = reloadErrorMessage
                } catch (_: Exception) {
                    hotReloadThrottler.recordFlushFailed()
                    reloadError = reloadErrorMessage
                } finally {
                    activeFlushCount = (activeFlushCount - 1).coerceAtLeast(0)
                    if (pendingHotReload && !workingBitmap.isRecycled) {
                        val shouldForce = pendingHotReloadForceImmediate
                        pendingHotReload = false
                        pendingHotReloadForceImmediate = false
                        scheduleHotReload(forceImmediate = shouldForce)
                    }
                }
            } else {
                hotReloadThrottler.markDirty()
                scheduleHotReload(forceImmediate = true)
            }
        } else {
            textureStore.get(currentId)?.let(onBoundLocalTexture)
        }
    }

    fun performUndo() {
        if (pendingFinish != null) return
        if (strokeEngine.undo()) {
            showClearUndoBanner = false
            rerasterizeCanvas()
            syncHistoryFlags()
            hotReloadThrottler.markDirty()
            scheduleHotReload(forceImmediate = true)
        }
    }

    fun performRedo() {
        if (pendingFinish != null) return
        if (strokeEngine.redo()) {
            showClearUndoBanner = false
            rerasterizeCanvas()
            syncHistoryFlags()
            hotReloadThrottler.markDirty()
            scheduleHotReload(forceImmediate = true)
        }
    }

    fun clearCanvas() {
        isKeypadPenDown = false
        if (strokeEngine.clearAll()) {
            showClearUndoBanner = true
            rerasterizeCanvas()
            syncHistoryFlags()
            hotReloadThrottler.markDirty()
            scheduleHotReload(forceImmediate = true)
        }
    }

    fun zoomOut() {
        val nextScale = (viewScale - SKETCHPAD_ZOOM_STEP)
            .coerceIn(SKETCHPAD_MIN_SCALE, SKETCHPAD_MAX_SCALE)
        viewScale = nextScale
        val (clampedX, clampedY) = clampPanForScale(nextScale, panX, panY)
        panX = clampedX
        panY = clampedY
    }

    fun zoomIn() {
        viewScale = (viewScale + SKETCHPAD_ZOOM_STEP)
            .coerceIn(SKETCHPAD_MIN_SCALE, SKETCHPAD_MAX_SCALE)
    }

    fun resetView() {
        viewScale = 1f
        panX = 0f
        panY = 0f
    }

    fun retryReload() {
        hotReloadThrottler.markDirty()
        scheduleHotReload(forceImmediate = true)
    }

    fun viewToCanvasCoords(vx: Float, vy: Float): Pair<Float, Float> {
        val boxW = max(1, canvasBoxSize.width).toFloat()
        val boxH = max(1, canvasBoxSize.height).toFloat()
        val cx = boxW / 2f
        val cy = boxH / 2f
        val unscaledX = (vx - cx - panX) / viewScale + cx
        val unscaledY = (vy - cy - panY) / viewScale + cy
        return (unscaledX / boxW) * canvasDim to (unscaledY / boxH) * canvasDim
    }

    fun clampPanForScale(scale: Float, x: Float, y: Float): Pair<Float, Float> {
        if (scale <= 1f + SKETCHPAD_SCALE_EPSILON) return 0f to 0f
        val maxPanX = (max(1, canvasBoxSize.width) * (scale - 1f) * 0.5f).coerceAtLeast(0f)
        val maxPanY = (max(1, canvasBoxSize.height) * (scale - 1f) * 0.5f).coerceAtLeast(0f)
        return x.coerceIn(-maxPanX, maxPanX) to y.coerceIn(-maxPanY, maxPanY)
    }

    private fun createKeypadSample(): StylusPointerSample {
        val canvasX = (cursorNormX.coerceIn(0f, 1f) * canvasDim).coerceIn(0f, canvasDim.toFloat())
        val canvasY = (cursorNormY.coerceIn(0f, 1f) * canvasDim).coerceIn(0f, canvasDim.toFloat())
        return StylusPointerSample(
            x = canvasX,
            y = canvasY,
            pressure = 1f,
            tilt = 0f,
            orientation = 0f,
            toolType = MotionEvent.TOOL_TYPE_FINGER,
            buttonState = 0,
            eventTimeMs = System.currentTimeMillis(),
        )
    }

    fun finalizeKeypadStroke() {
        isKeypadPenDown = false
        if (strokeEngine.isStrokeInProgress) {
            val _ = strokeEngine.endStroke()
            rerasterizeCanvas()
            syncHistoryFlags()
            hotReloadThrottler.markDirty()
            scheduleHotReload(forceImmediate = true)
        }
    }

    fun toggleKeypadPen() {
        if (isKeypadPenDown) {
            finalizeKeypadStroke()
        } else {
            showClearUndoBanner = false
            isKeypadPenDown = true
            val _ = strokeEngine.beginStroke(createKeypadSample(), currentBrushConfig())
            rerasterizeCanvas()
            hotReloadThrottler.markDirty()
        }
    }

    fun stepKeypadDirection(dx: Int, dy: Int) {
        if (isKeypadPanMode) {
            val stepX = max(SKETCHPAD_KEYPAD_MIN_PAN_STEP_PX, canvasBoxSize.width * SKETCHPAD_KEYPAD_PAN_STEP_FRACTION)
            val stepY = max(SKETCHPAD_KEYPAD_MIN_PAN_STEP_PX, canvasBoxSize.height * SKETCHPAD_KEYPAD_PAN_STEP_FRACTION)
            val (clampedX, clampedY) = clampPanForScale(
                scale = viewScale,
                x = panX - dx * stepX,
                y = panY - dy * stepY,
            )
            panX = clampedX
            panY = clampedY
        } else {
            cursorNormX = (cursorNormX + dx * SKETCHPAD_KEYPAD_CURSOR_STEP).coerceIn(0f, 1f)
            cursorNormY = (cursorNormY + dy * SKETCHPAD_KEYPAD_CURSOR_STEP).coerceIn(0f, 1f)
            if (isKeypadPenDown) {
                val cfg = currentBrushConfig()
                val sample = createKeypadSample()
                if (!strokeEngine.isStrokeInProgress) {
                    showClearUndoBanner = false
                    val _ = strokeEngine.beginStroke(sample, cfg)
                }
                if (strokeEngine.appendSamples(listOf(sample), cfg)) {
                    rerasterizeCanvas()
                    hotReloadThrottler.markDirty()
                    scheduleHotReload(forceImmediate = false)
                }
            }
        }
    }

    fun requestFinish(action: SketchpadFinishAction) {
        if (pendingFinish != null || showDiscardConfirmation) return
        isKeypadPenDown = false
        if (strokeEngine.isStrokeInProgress) {
            val _ = strokeEngine.endStroke()
            rerasterizeCanvas()
            syncHistoryFlags()
            hotReloadThrottler.markDirty()
        }
        if (activeFlushCount == 0) reloadError = null
        pendingFinish = action
    }
}

private suspend fun flushSketchpadSnapshot(
    snapshot: Bitmap,
    reloadMutex: Mutex,
    currentId: UUID?,
    maxTierDim: Int,
    displayName: String,
    textureStore: LocalTextureStore,
    extractRgbaBottomUp: (Bitmap, Int) -> LocalTextureBitmapHelper.ExtractedRgbaBuffer,
    registerLocalTexture: (
        displayName: String,
        width: Int,
        height: Int,
        rgbaBottomUp: ByteArray,
        hasAlpha: Boolean,
        pngBytes: ByteArray,
    ) -> Pair<LocalTextureEntry, List<UUID>>,
    hotReloadLocalTexture: (
        (
            localTextureId: UUID,
            width: Int,
            height: Int,
            rgbaBottomUp: ByteArray,
            hasAlpha: Boolean,
            pngBytes: ByteArray,
        ) -> LocalTextureEntry?
    )?,
    onEvictLocalTextureIds: (Collection<UUID>) -> Unit,
    onBoundLocalTexture: (LocalTextureEntry) -> Unit,
    onActiveTextureIdChanged: (UUID) -> Unit,
    onHotReloadSucceeded: () -> Unit,
    onClearError: () -> Unit,
    onFlushFailed: () -> Unit,
) {
    reloadMutex.withLock {
        if (currentId == null) {
            val (entry, evicted) = withContext(Dispatchers.Default) {
                val extracted = extractRgbaBottomUp(snapshot, maxTierDim)
                registerLocalTexture(
                    displayName,
                    extracted.width,
                    extracted.height,
                    extracted.rgbaBottomUp,
                    extracted.hasAlpha,
                    ByteArray(0),
                )
            }
            onEvictLocalTextureIds(evicted)
            onActiveTextureIdChanged(entry.id)
            onClearError()
            onBoundLocalTexture(entry)
        } else if (hotReloadLocalTexture != null) {
            val updated = withContext(Dispatchers.Default) {
                val extracted = extractRgbaBottomUp(snapshot, maxTierDim)
                hotReloadLocalTexture(
                    currentId,
                    extracted.width,
                    extracted.height,
                    extracted.rgbaBottomUp,
                    extracted.hasAlpha,
                    ByteArray(0),
                )
            }
            if (updated != null) {
                onHotReloadSucceeded()
                onClearError()
            } else {
                onFlushFailed()
            }
        } else {
            val (entry, evicted) = withContext(Dispatchers.Default) {
                val extracted = extractRgbaBottomUp(snapshot, maxTierDim)
                registerLocalTexture(
                    displayName,
                    extracted.width,
                    extracted.height,
                    extracted.rgbaBottomUp,
                    extracted.hasAlpha,
                    ByteArray(0),
                )
            }
            val _ = textureStore.removeTexture(currentId)
            onEvictLocalTextureIds(evicted)
            onActiveTextureIdChanged(entry.id)
            onHotReloadSucceeded()
            onClearError()
            onBoundLocalTexture(entry)
        }
    }
}

@Composable
private fun SketchpadStatusBanners(
    targetSubtitle: String?,
    canvasDim: Int,
    maxTierDim: Int,
    showClearUndoBanner: Boolean,
    canUndo: Boolean,
    reloadError: String?,
    isFlushing: Boolean,
    pendingFinish: SketchpadFinishAction?,
    onPerformUndo: () -> Unit,
    onRetryReload: () -> Unit,
) {
    val contentCs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    Text(
        text = targetSubtitle ?: stringResource(
            BuildStudioR.string.sketchpad_resolution_status,
            canvasDim,
            canvasDim,
            maxTierDim,
        ),
        style = MaterialTheme.typography.labelSmall,
        color = contentCs.onSurfaceVariant,
        modifier = Modifier.testTag("sketchpad_resolution_badge"),
    )

    if (showClearUndoBanner && canUndo) {
        ThemedInlineStatusBanner(
            message = stringResource(BuildStudioR.string.sketchpad_cleared_undo_banner),
            tone = StatusBadgeTone.NEUTRAL,
            icon = null,
            modifier = Modifier.testTag("sketchpad_clear_undo_banner"),
            trailingAction = {
                ThemedButton(
                    onClick = onPerformUndo,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("sketchpad_clear_undo_btn"),
                ) {
                    Text(text = stringResource(BuildStudioR.string.sketchpad_clear_undo_action))
                }
            },
        )
    }

    reloadError?.let { err ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("sketchpad_reload_error_banner"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Text(
                text = err,
                color = contentCs.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .weight(1f)
                    .linkpointAssertiveAlert()
                    .testTag("sketchpad_reload_error_text"),
            )
            ThemedButton(
                enabled = !isFlushing && pendingFinish == null,
                onClick = onRetryReload,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("sketchpad_reload_retry_btn"),
            ) {
                Text(stringResource(BuildStudioR.string.sketchpad_reload_retry_action))
            }
        }
    }
}

@Composable
private fun SketchpadToolbarAndUvOverlay(
    viewScale: Float,
    isEraser: Boolean,
    isKeypadPanMode: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    canClear: Boolean,
    pendingFinish: SketchpadFinishAction?,
    uvOverlay: SecondLifeUvOverlay,
    onToggleEraser: () -> Unit,
    onToggleKeypadPanMode: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onClear: () -> Unit,
    onZoomOut: () -> Unit,
    onZoomIn: () -> Unit,
    onResetView: () -> Unit,
    onSelectUvOverlay: (SecondLifeUvOverlay) -> Unit,
) {
    val contentCs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val canZoomOut = viewScale > SKETCHPAD_MIN_SCALE + SKETCHPAD_SCALE_EPSILON
    val canZoomIn = viewScale < SKETCHPAD_MAX_SCALE - SKETCHPAD_SCALE_EPSILON

    // Action toolbar: Brush/Eraser, Pan/Draw mode, Undo, Redo, Clear, Zoom Out, Zoom In, Reset View
    ThemedFlowActionRow(
        horizontalSpacing = densityTokens.listSpacing,
        verticalSpacing = densityTokens.listSpacing,
        itemVerticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.testTag("sketchpad_toolbar"),
    ) {
        ThemedChip(
            label = stringResource(
                if (isEraser) {
                    ViewerResourceBridge.stringResByName("sketchpad_tool_eraser", "Eraser")
                } else {
                    ViewerResourceBridge.stringResByName("sketchpad_tool_brush", "Brush")
                },
            ),
            icon = if (isEraser) LinkpointIcons.Action.AutoFixNormal else LinkpointIcons.Action.Brush,
            selected = isEraser,
            active = isEraser,
            onClick = onToggleEraser,
            modifier = Modifier.testTag("sketchpad_eraser_toggle"),
        )
        ThemedChip(
            label = if (isKeypadPanMode) {
                viewerStringResource("sketchpad_mode_pan", "Pan")
            } else {
                viewerStringResource("sketchpad_mode_draw", "Draw")
            },
            icon = if (isKeypadPanMode) LinkpointIcons.Action.MoveObject else LinkpointIcons.Action.Brush,
            selected = isKeypadPanMode,
            active = isKeypadPanMode,
            onClick = onToggleKeypadPanMode,
            modifier = Modifier.testTag("sketchpad_pan_mode_toggle"),
        )
        ThemedIconButton(
            enabled = canUndo && pendingFinish == null,
            onClick = onUndo,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("sketchpad_undo_btn"),
        ) {
            Icon(
                LinkpointIcons.Action.Undo,
                contentDescription = stringResource(BuildStudioR.string.sketchpad_undo_cd),
            )
        }
        ThemedIconButton(
            enabled = canRedo && pendingFinish == null,
            onClick = onRedo,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("sketchpad_redo_btn"),
        ) {
            Icon(
                LinkpointIcons.Action.Redo,
                contentDescription = stringResource(BuildStudioR.string.sketchpad_redo_cd),
            )
        }
        ThemedIconButton(
            enabled = canClear && pendingFinish == null,
            onClick = onClear,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("sketchpad_clear_btn"),
        ) {
            val stateTokens = rememberThemedControlStateTokens()
            Icon(
                LinkpointIcons.Action.ClearList,
                contentDescription = stringResource(BuildStudioR.string.sketchpad_clear_cd),
                tint = if (canClear) contentCs.error else stateTokens.destructiveDisabledContentColor,
            )
        }
        ThemedIconButton(
            enabled = canZoomOut,
            onClick = onZoomOut,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("sketchpad_zoom_out_btn"),
        ) {
            Icon(
                LinkpointIcons.Action.Decrease,
                contentDescription = stringResource(BuildStudioR.string.sketchpad_zoom_out_cd),
            )
        }
        ThemedIconButton(
            enabled = canZoomIn,
            onClick = onZoomIn,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("sketchpad_zoom_in_btn"),
        ) {
            Icon(
                LinkpointIcons.Action.Add,
                contentDescription = stringResource(BuildStudioR.string.sketchpad_zoom_in_cd),
            )
        }
        ThemedIconButton(
            onClick = onResetView,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("sketchpad_reset_view_btn"),
        ) {
            Icon(
                LinkpointIcons.World.FocusCamera,
                contentDescription = stringResource(BuildStudioR.string.sketchpad_reset_view_cd),
            )
        }
    }

    // UV overlay toggle bar: Off, Head, Upper, Lower
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        for (overlay in SecondLifeUvOverlay.entries) {
            val labelRes = when (overlay) {
                SecondLifeUvOverlay.NONE -> BuildStudioR.string.sketchpad_uv_none
                SecondLifeUvOverlay.HEAD -> ViewerResourceBridge.stringResByName("sketchpad_uv_head", "Head UV")
                SecondLifeUvOverlay.UPPER -> ViewerResourceBridge.stringResByName("sketchpad_uv_upper", "Upper UV")
                SecondLifeUvOverlay.LOWER -> ViewerResourceBridge.stringResByName("sketchpad_uv_lower", "Lower UV")
            }
            ThemedChip(
                label = stringResource(labelRes),
                icon = if (overlay != SecondLifeUvOverlay.NONE) LinkpointIcons.World.GridNetwork else null,
                selected = uvOverlay == overlay,
                active = uvOverlay == overlay,
                onClick = { onSelectUvOverlay(overlay) },
                modifier = Modifier.testTag("sketchpad_uv_${overlay.name.lowercase()}"),
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ColumnScope.SketchpadDrawingCanvas(
    state: SketchpadState,
    canvasInteractive: Boolean,
) {
    val contentCs = MaterialTheme.colorScheme
    val canvasCd = viewerStringResource("sketchpad_canvas_cd", "UV texture drawing canvas")
    val activeToolLabel = stringResource(
        if (state.isEraser) {
            ViewerResourceBridge.stringResByName("sketchpad_tool_eraser", "Eraser")
        } else {
            ViewerResourceBridge.stringResByName("sketchpad_tool_brush", "Brush")
        },
    )
    val zoomPercent = (state.viewScale * 100f).roundToInt()
    val canvasState = when {
        state.isKeypadPanMode -> viewerStringResource(
            "sketchpad_canvas_state_pan",
            "Zoom %1\$d%%, %2\$s, Pan mode",
            zoomPercent,
            activeToolLabel,
        )

        state.isCanvasCaptured && state.isKeypadPenDown -> viewerStringResource(
            "sketchpad_canvas_state_pen_down",
            "Zoom %1\$d%%, %2\$s, Pen down",
            zoomPercent,
            activeToolLabel,
        )

        state.isCanvasCaptured -> viewerStringResource(
            "sketchpad_canvas_state_pen_up",
            "Zoom %1\$d%%, %2\$s, Pen up",
            zoomPercent,
            activeToolLabel,
        )

        else -> viewerStringResource(
            "sketchpad_canvas_state",
            "Zoom %1\$d%%, %2\$s",
            zoomPercent,
            activeToolLabel,
        )
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = Color.Transparent,
        applySurfaceTreatment = false,
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .viewportBoundedAspectRatio(
                ratio = 1f,
                compactHeightFraction = SKETCHPAD_CANVAS_COMPACT_HEIGHT_FRACTION,
                minHeight = 140.dp,
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(LocalLinkpointLook.current.tileShape)
                .edgeDragGestureExclusion(enabled = canvasInteractive)
                .onFocusChanged { focusState ->
                    state.isCanvasFocused = focusState.hasFocus
                }
                .linkpointDpadCapture(
                    shape = LocalLinkpointLook.current.tileShape,
                    baseStateDescription = canvasState,
                    captureEnabled = canvasInteractive,
                    onCaptureChanged = { state.isCanvasCaptured = it },
                    onExitCapture = state::finalizeKeypadStroke,
                    onCapturedKeyEvent = { event ->
                        if (!canvasInteractive || event.type != KeyEventType.KeyDown) {
                            return@linkpointDpadCapture false
                        }
                        when (event.key) {
                            Key.DirectionUp -> {
                                state.stepKeypadDirection(dx = 0, dy = -1)
                                true
                            }

                            Key.DirectionDown -> {
                                state.stepKeypadDirection(dx = 0, dy = 1)
                                true
                            }

                            Key.DirectionLeft -> {
                                state.stepKeypadDirection(dx = -1, dy = 0)
                                true
                            }

                            Key.DirectionRight -> {
                                state.stepKeypadDirection(dx = 1, dy = 0)
                                true
                            }

                            Key.DirectionCenter,
                            Key.Enter,
                            Key.NumPadEnter,
                            Key.Spacebar,
                            -> {
                                if (!state.isKeypadPanMode) {
                                    state.toggleKeypadPen()
                                }
                                true
                            }

                            else -> false
                        }
                    },
                )
                .semantics {
                    contentDescription = canvasCd
                    if (!state.isCanvasCaptured) {
                        stateDescription = canvasState
                    }
                }
                .onSizeChanged { state.canvasBoxSize = it }
                .pointerInteropFilter { event ->
                    if (!canvasInteractive) return@pointerInteropFilter true
                    state.isKeypadPenDown = false
                    val actionMasked = event.actionMasked
                    val actionIndex = event.actionIndex
                    val toolType = event.getToolType(actionIndex)
                    val route = state.strokeEngine.routePointer(
                        actionMasked = actionMasked,
                        toolType = toolType,
                        pointerCount = event.pointerCount,
                    )
                    state.syncHistoryFlags()

                    when (route) {
                        SketchPointerRoute.REJECT_PALM -> true

                        SketchPointerRoute.PAN_ZOOM -> {
                            if (state.strokeEngine.isStrokeInProgress) {
                                state.strokeEngine.cancelStroke()
                                state.rerasterizeCanvas()
                            }
                            when (actionMasked) {
                                MotionEvent.ACTION_DOWN,
                                MotionEvent.ACTION_POINTER_DOWN,
                                -> {
                                    state.isPanning = true
                                    val (fx, fy, span) = computeGestureFocusAndSpan(event)
                                    state.lastPanFocusX = fx
                                    state.lastPanFocusY = fy
                                    state.lastPinchSpan = span
                                }

                                MotionEvent.ACTION_MOVE -> {
                                    if (state.isPanning) {
                                        val (fx, fy, span) = computeGestureFocusAndSpan(event)
                                        state.panX += (fx - state.lastPanFocusX)
                                        state.panY += (fy - state.lastPanFocusY)
                                        if (event.pointerCount >= 2 && state.lastPinchSpan > 10f && span > 10f) {
                                            state.viewScale = (state.viewScale * (span / state.lastPinchSpan))
                                                .coerceIn(SKETCHPAD_MIN_SCALE, SKETCHPAD_MAX_SCALE)
                                        }
                                        state.lastPanFocusX = fx
                                        state.lastPanFocusY = fy
                                        state.lastPinchSpan = span
                                    }
                                }

                                MotionEvent.ACTION_UP,
                                MotionEvent.ACTION_POINTER_UP,
                                MotionEvent.ACTION_CANCEL,
                                -> {
                                    if (event.pointerCount <= 1 || actionMasked == MotionEvent.ACTION_CANCEL) {
                                        state.isPanning = false
                                    } else {
                                        val (fx, fy, span) = computeGestureFocusAndSpan(event, ignoreIndex = actionIndex)
                                        state.lastPanFocusX = fx
                                        state.lastPanFocusY = fy
                                        state.lastPinchSpan = span
                                    }
                                }
                            }
                            true
                        }

                        SketchPointerRoute.DRAW -> {
                            state.isPanning = false
                            val cfg = state.currentBrushConfig()
                            val samples = StylusStrokeEngine.extractMotionSamples(
                                event = event,
                                pointerIndex = 0,
                                viewToCanvas = state::viewToCanvasCoords,
                            )
                            when (actionMasked) {
                                MotionEvent.ACTION_DOWN -> {
                                    state.showClearUndoBanner = false
                                    samples.firstOrNull()?.let { first ->
                                        val _ = state.strokeEngine.beginStroke(first, cfg)
                                        state.rerasterizeCanvas()
                                        state.hotReloadThrottler.markDirty()
                                    }
                                }

                                MotionEvent.ACTION_MOVE -> {
                                    if (!state.strokeEngine.isStrokeInProgress) {
                                        state.showClearUndoBanner = false
                                        samples.firstOrNull()?.let { val _ = state.strokeEngine.beginStroke(it, cfg) }
                                    }
                                    if (state.strokeEngine.appendSamples(samples, cfg)) {
                                        state.rerasterizeCanvas()
                                        state.hotReloadThrottler.markDirty()
                                        state.scheduleHotReload(forceImmediate = false)
                                    }
                                }

                                MotionEvent.ACTION_UP -> {
                                    val _ = state.strokeEngine.appendSamples(samples, cfg)
                                    val _ = state.strokeEngine.endStroke()
                                    state.rerasterizeCanvas()
                                    state.syncHistoryFlags()
                                    state.hotReloadThrottler.markDirty()
                                    state.scheduleHotReload(forceImmediate = true)
                                }

                                MotionEvent.ACTION_CANCEL -> {
                                    state.strokeEngine.cancelStroke()
                                    state.rerasterizeCanvas()
                                    state.syncHistoryFlags()
                                }
                            }
                            true
                        }
                    }
                }
                .testTag("sketchpad_canvas"),
        ) {
            val rev = state.canvasRevision
            val overlayColor = contentCs.primary.copy(alpha = 0.72f)
            val cursorSurfaceColor = contentCs.surface
            val cursorAccent = if (state.isKeypadPenDown) contentCs.tertiary else contentCs.primary
            val uvPolylines = remember(state.uvOverlay) { SecondLifeUvTemplates.polylinesFor(state.uvOverlay) }
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawSketchpadCanvas(
                    workingBitmap = state.workingBitmap,
                    rev = rev,
                    panX = state.panX,
                    panY = state.panY,
                    viewScale = state.viewScale,
                    uvPolylines = uvPolylines,
                    overlayColor = overlayColor,
                    showCursor = state.isCanvasFocused || state.isCanvasCaptured,
                    cursorNormX = state.cursorNormX,
                    cursorNormY = state.cursorNormY,
                    isKeypadPenDown = state.isKeypadPenDown,
                    cursorSurfaceColor = cursorSurfaceColor,
                    cursorAccent = cursorAccent,
                )
            }
        }
    }
}

private fun DrawScope.drawSketchpadCanvas(
    workingBitmap: Bitmap,
    rev: Long,
    panX: Float,
    panY: Float,
    viewScale: Float,
    uvPolylines: List<UvWireframePolyline>,
    overlayColor: Color,
    showCursor: Boolean,
    cursorNormX: Float,
    cursorNormY: Float,
    isKeypadPenDown: Boolean,
    cursorSurfaceColor: Color,
    cursorAccent: Color,
) {
    // 1. Alpha transparency checkerboard backdrop
    val tilePx = 16.dp.toPx().coerceAtLeast(8f)
    val cols = (size.width / tilePx).toInt() + 1
    val rows = (size.height / tilePx).toInt() + 1
    for (r in 0 until rows) {
        for (c in 0 until cols) {
            val light = ((r + c) and 1) == 0
            drawRect(
                color = if (light) Color(0xFFD9DCE0) else Color(0xFFB5BAC2), // guardrail-allow-hardcoded-color: neutral alpha-transparency checkerboard backdrop
                topLeft = Offset(c * tilePx, r * tilePx),
                size = Size(tilePx, tilePx),
            )
        }
    }

    // 2. Transformed canvas bitmap & non-destructive UV wireframe overlay
    withTransform({
        translate(left = panX, top = panY)
        scale(scaleX = viewScale, scaleY = viewScale, pivot = center)
    }) {
        // Read rev so Compose redraws whenever workingBitmap pixels update.
        if (rev >= 0L && !workingBitmap.isRecycled) {
            drawImage(
                image = workingBitmap.asImageBitmap(),
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(workingBitmap.width, workingBitmap.height),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            )
        }

        if (uvPolylines.isNotEmpty()) {
            val strokeW = (1.25.dp.toPx() / viewScale).coerceIn(0.75f, 3f)
            for (poly in uvPolylines) {
                val path = Path()
                poly.points.forEachIndexed { index, pt ->
                    val px = pt.u * size.width
                    val py = pt.v * size.height
                    if (index == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                if (poly.closed) path.close()
                drawPath(
                    path = path,
                    color = overlayColor,
                    style = Stroke(width = strokeW),
                )
            }
        }

        if (showCursor) {
            val cursorCenter = Offset(
                x = cursorNormX.coerceIn(0f, 1f) * size.width,
                y = cursorNormY.coerceIn(0f, 1f) * size.height,
            )
            val reticleRadius = (9.dp.toPx() / viewScale).coerceIn(3f, 18f)
            val crosshairArm = (5.dp.toPx() / viewScale).coerceIn(2f, 10f)
            val haloStroke = (3.5.dp.toPx() / viewScale).coerceIn(1.5f, 6f)
            val innerStroke = (1.75.dp.toPx() / viewScale).coerceIn(0.8f, 3.5f)

            drawCircle(
                color = cursorSurfaceColor,
                radius = reticleRadius,
                center = cursorCenter,
                style = Stroke(width = haloStroke),
            )
            drawCircle(
                color = cursorAccent,
                radius = reticleRadius,
                center = cursorCenter,
                style = Stroke(width = innerStroke),
            )
            drawLine(
                color = cursorSurfaceColor,
                start = Offset(cursorCenter.x - reticleRadius - crosshairArm, cursorCenter.y),
                end = Offset(cursorCenter.x + reticleRadius + crosshairArm, cursorCenter.y),
                strokeWidth = haloStroke,
            )
            drawLine(
                color = cursorSurfaceColor,
                start = Offset(cursorCenter.x, cursorCenter.y - reticleRadius - crosshairArm),
                end = Offset(cursorCenter.x, cursorCenter.y + reticleRadius + crosshairArm),
                strokeWidth = haloStroke,
            )
            drawLine(
                color = cursorAccent,
                start = Offset(cursorCenter.x - reticleRadius - crosshairArm, cursorCenter.y),
                end = Offset(cursorCenter.x + reticleRadius + crosshairArm, cursorCenter.y),
                strokeWidth = innerStroke,
            )
            drawLine(
                color = cursorAccent,
                start = Offset(cursorCenter.x, cursorCenter.y - reticleRadius - crosshairArm),
                end = Offset(cursorCenter.x, cursorCenter.y + reticleRadius + crosshairArm),
                strokeWidth = innerStroke,
            )
            if (isKeypadPenDown) {
                drawCircle(
                    color = cursorAccent,
                    radius = (reticleRadius * 0.35f).coerceAtLeast(1.5f),
                    center = cursorCenter,
                )
            }
        }
    }
}

@Composable
private fun SketchpadControlsPane(
    modifier: Modifier,
    selectedColorArgb: Int,
    isEraser: Boolean,
    brushRadiusPx: Float,
    brushOpacity: Float,
    stylusModeActive: Boolean,
    hotReloadCount: Int,
    onSelectColor: (Int) -> Unit,
    onBrushRadiusChange: (Float) -> Unit,
    onBrushOpacityChange: (Float) -> Unit,
) {
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val contentCs = MaterialTheme.colorScheme
    Column(
        modifier = modifier.testTag("sketchpad_controls_pane"),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        // Color swatches
        FlowRow(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            val swatchShape = look.badgeShape
            SKETCHPAD_SWATCHES.forEachIndexed { index, swatch ->
                val isSelected = !isEraser && selectedColorArgb == swatch.argb
                val swatchName = stringResource(swatch.nameRes)
                val swatchCd = viewerStringResource("sketchpad_color_swatch_cd", "Select brush color %1\$s", swatchName)
                val swatchColor = Color(swatch.argb)
                val checkTint = ColorContrast.ensureMinContrast(
                    fg = contentCs.onPrimary,
                    bg = swatchColor,
                    minRatio = look.textFloor,
                )
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(swatchShape)
                        .themedAudioSelectable(
                            shape = swatchShape,
                            drawBorder = false,
                            selected = isSelected,
                            role = Role.RadioButton,
                            sound = UiInteractionSound.SELECTION_TICK,
                            onClick = { onSelectColor(swatch.argb) },
                        )
                        .semantics { contentDescription = swatchCd }
                        .testTag("sketchpad_color_$index"),
                    contentAlignment = Alignment.Center,
                ) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = swatchShape,
                        containerColor = swatchColor,
                        border = look.borderStroke(
                            color = if (isSelected) contentCs.primary else contentCs.outline,
                            width = if (isSelected) look.emphasisBorderWidth(3.dp) else 1.dp,
                        ),
                        applySurfaceTreatment = false,
                        modifier = Modifier.size(30.dp),
                    ) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isSelected) {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Confirm,
                                    contentDescription = null,
                                    tint = checkTint,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Brush Size & Opacity sliders
        val brushSizeValueText = viewerStringResource("sketchpad_brush_size_value", "%1\$d px", brushRadiusPx.roundToInt())
        ThemedLabeledSlider(
            label = viewerStringResource("sketchpad_brush_size_label", "Brush size"),
            value = brushRadiusPx,
            onValueChange = onBrushRadiusChange,
            valueRange = 2f..40f,
            valueFormatter = { brushSizeValueText },
            sliderModifier = Modifier.testTag("sketchpad_size_slider"),
        )
        ThemedLabeledSlider(
            label = viewerStringResource("sketchpad_opacity_label", "Opacity"),
            value = brushOpacity,
            onValueChange = onBrushOpacityChange,
            valueRange = 0.1f..1f,
            unit = SliderValueUnit.PERCENT,
            sliderModifier = Modifier.testTag("sketchpad_opacity_slider"),
        )

        // Live status line (stylus palm-rejection mode + live hot-reload counter)
        val statusText = if (stylusModeActive) {
            stringResource(BuildStudioR.string.sketchpad_status_stylus_active, hotReloadCount)
        } else {
            stringResource(BuildStudioR.string.sketchpad_status_finger_fallback, hotReloadCount)
        }
        Text(
            text = statusText,
            style = MaterialTheme.typography.labelSmall,
            color = contentCs.onSurfaceVariant,
            modifier = Modifier
                .linkpointPoliteStatus()
                .testTag("sketchpad_live_status"),
        )
    }
}

private fun computeGestureFocusAndSpan(
    event: MotionEvent,
    ignoreIndex: Int = -1,
): Triple<Float, Float, Float> {
    var sumX = 0f
    var sumY = 0f
    var count = 0
    for (i in 0 until event.pointerCount) {
        if (i == ignoreIndex) continue
        sumX += event.getX(i)
        sumY += event.getY(i)
        count += 1
    }
    if (count == 0) return Triple(0f, 0f, 0f)
    val fx = sumX / count
    val fy = sumY / count
    var spanSum = 0f
    for (i in 0 until event.pointerCount) {
        if (i == ignoreIndex) continue
        spanSum += hypot((event.getX(i) - fx).toDouble(), (event.getY(i) - fy).toDouble()).toFloat()
    }
    val span = (spanSum / count) * 2f
    return Triple(fx, fy, span)
}
