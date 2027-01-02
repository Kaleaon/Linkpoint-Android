package app.linkpoint.viewer.ui

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.resolveViewportDualToneStrokeColors
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.LocalAdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.viewportBoundedAspectRatio
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import android.util.Size as AndroidSize
import app.linkpoint.feature.buildstudio.R as BuildStudioR

interface CameraColorSessionHandle {
    val hasTorch: Boolean
    fun setTorchEnabled(enabled: Boolean)
}

typealias CameraColorSessionBinder = (
    previewView: PreviewView,
    lifecycleOwner: LifecycleOwner,
    useFrontCamera: Boolean,
    analysisExecutor: ExecutorService,
    dialogDisposed: AtomicBoolean,
    isFrozen: AtomicBoolean,
    onSample: (CameraColorFrameSample) -> Unit,
    onBound: (CameraColorSessionHandle) -> Unit,
    onError: (Throwable) -> Unit,
) -> () -> Unit

private fun buildColorAnalysisResolutionSelector(): ResolutionSelector = ResolutionSelector.Builder()
    .setResolutionStrategy(
        ResolutionStrategy(
            AndroidSize(320, 240),
            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
        ),
    )
    .build()

private fun defaultCameraColorSessionBinder(
    previewView: PreviewView,
    lifecycleOwner: LifecycleOwner,
    useFrontCamera: Boolean,
    analysisExecutor: ExecutorService,
    dialogDisposed: AtomicBoolean,
    isFrozen: AtomicBoolean,
    onSample: (CameraColorFrameSample) -> Unit,
    onBound: (CameraColorSessionHandle) -> Unit,
    onError: (Throwable) -> Unit,
): () -> Unit {
    val ctx = previewView.context
    val mainExecutor = ctx.mainExecutor
    return bindCameraXSession(
        context = ctx,
        lifecycleOwner = lifecycleOwner,
        useFrontCamera = useFrontCamera,
        unbindPolicy = CameraXUnbindPolicy.UNBIND_ALL,
        fallbackPolicy = CameraXLensFallbackPolicy.STRICT,
        externalDisposed = dialogDisposed::get,
        mainExecutor = mainExecutor,
        buildUseCases = { isDisposed ->
            val preview = Preview.Builder().build().apply {
                surfaceProvider = previewView.surfaceProvider
            }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setResolutionSelector(buildColorAnalysisResolutionSelector())
                .build()
            analysis.setAnalyzer(analysisExecutor) { image ->
                try {
                    if (isDisposed() || isFrozen.get()) {
                        return@setAnalyzer
                    }
                    val sample = BuildStudioColorSamplerLogic.analyzeImageProxy(image)
                        ?: return@setAnalyzer
                    mainExecutor.execute {
                        if (!isDisposed() && !isFrozen.get()) {
                            onSample(sample)
                        }
                    }
                } finally {
                    image.close()
                }
            }
            listOf(preview, analysis)
        },
        onBound = { session ->
            val camera = session.camera
            val hasFlash = camera != null &&
                camera.cameraInfo.hasFlashUnit() &&
                session.selector == CameraSelector.DEFAULT_BACK_CAMERA
            onBound(
                object : CameraColorSessionHandle {
                    override val hasTorch: Boolean = hasFlash
                    override fun setTorchEnabled(enabled: Boolean) {
                        if (hasFlash && !session.isDisposed()) {
                            val _ = runCatching { camera.cameraControl.enableTorch(enabled) }
                        }
                    }
                },
            )
        },
        onError = onError,
    )
}

/**
 * Live CameraX color eyedropper dialog using `Preview` + `ImageAnalysis` (`STRATEGY_KEEP_ONLY_LATEST`).
 *
 * Averages the center reticle off the main thread, supports freezing a frame to extract up to 5
 * dominant palette swatches, toggling front/rear camera and torch, and degrades gracefully when
 * camera permission is denied or camera hardware is unavailable.
 */
@Composable
fun CameraColorEyedropperDialog(
    hasCameraHardware: Boolean,
    cameraPermissionGranted: Boolean,
    cameraPermissionDenied: Boolean,
    onRequestCameraPermission: () -> Unit,
    onColorSelected: (SampledSrgbColor) -> Unit,
    onDismiss: () -> Unit,
    onFallbackToViewport: (() -> Unit)? = null,
    onFallbackToManualPicker: (() -> Unit)? = null,
    cameraSessionBinder: CameraColorSessionBinder? = null,
    isCameraPermissionPermanentlyDenied: Boolean = false,
    onOpenAppSettings: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalLinkpointLook.current.densityTokens
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val dialogDisposed = remember { AtomicBoolean(false) }
    val isFrozenFlag = remember { AtomicBoolean(false) }

    var useFrontCamera by remember { mutableStateOf(false) }
    var torchEnabled by remember { mutableStateOf(false) }
    var isFrozen by remember { mutableStateOf(false) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var sessionHandle by remember { mutableStateOf<CameraColorSessionHandle?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var liveSample by remember { mutableStateOf<CameraColorFrameSample?>(null) }
    var dominantPalette by remember { mutableStateOf<List<SampledSrgbColor>>(emptyList()) }

    val activeColor = liveSample?.centerColor ?: SampledSrgbColor.WHITE
    val canRunCamera = hasCameraHardware && cameraPermissionGranted

    DisposableEffect(Unit) {
        onDispose {
            dialogDisposed.set(true)
            sessionHandle?.setTorchEnabled(false)
            analysisExecutor.shutdown()
        }
    }

    DisposableEffect(canRunCamera, previewView, lifecycleOwner, useFrontCamera, cameraSessionBinder) {
        val activePreview = previewView
        if (!canRunCamera || activePreview == null) {
            sessionHandle = null
            onDispose {}
        } else {
            val binder = cameraSessionBinder ?: ::defaultCameraColorSessionBinder
            val unbind = binder(
                activePreview,
                lifecycleOwner,
                useFrontCamera,
                analysisExecutor,
                dialogDisposed,
                isFrozenFlag,
                { sample -> liveSample = sample },
                { handle ->
                    sessionHandle = handle
                    cameraError = null
                    if (torchEnabled && handle.hasTorch && !useFrontCamera) {
                        handle.setTorchEnabled(true)
                    } else if (!handle.hasTorch || useFrontCamera) {
                        torchEnabled = false
                    }
                },
                { err ->
                    sessionHandle = null
                    cameraError = err.toUserFacingError(
                        context = ctx,
                        fallbackResId = ViewerResourceBridge.stringResByName("upload_camera_unavailable", "Camera preview unavailable on this device."),
                        logTag = "CameraTextureCapture",
                    )
                },
            )
            onDispose {
                sessionHandle?.setTorchEnabled(false)
                sessionHandle = null
                unbind()
            }
        }
    }

    fun toggleFreeze() {
        val nextFrozen = !isFrozen
        isFrozen = nextFrozen
        isFrozenFlag.set(nextFrozen)
        if (nextFrozen) {
            val grid = liveSample?.gridArgbSamples
            if (grid != null && grid.isNotEmpty()) {
                val mainExecutor = ctx.mainExecutor
                if (!analysisExecutor.isShutdown) {
                    analysisExecutor.execute {
                        val extracted = BuildStudioColorSamplerLogic.extractDominantPalette(
                            argbSamples = grid,
                            maxSwatches = BuildStudioColorSamplerLogic.MAX_DOMINANT_PALETTE_SWATCHES,
                        )
                        mainExecutor.execute {
                            if (!dialogDisposed.get() && isFrozenFlag.get()) {
                                dominantPalette = extracted
                            }
                        }
                    }
                } else {
                    dominantPalette = BuildStudioColorSamplerLogic.extractDominantPalette(
                        argbSamples = grid,
                        maxSwatches = BuildStudioColorSamplerLogic.MAX_DOMINANT_PALETTE_SWATCHES,
                    )
                }
            } else {
                dominantPalette = listOf(activeColor)
            }
        } else {
            dominantPalette = emptyList()
        }
    }

    val hexLabel = activeColor.toHexString()
    val rgbLabel = stringResource(BuildStudioR.string.world_build_studio_rgb_channels, activeColor.red8, activeColor.green8, activeColor.blue8)

    ThemedDialog(
        title = stringResource(BuildStudioR.string.world_build_studio_camera_eyedropper_title),
        onDismissRequest = onDismiss,
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("camera_eyedropper_cancel_btn"),
            ) {
                Text(viewerStringResource("world_build_studio_close", "Close"))
            }
        },
        confirmButton = if (canRunCamera && cameraError == null) {
            {
                ThemedButton(
                    onClick = { onColorSelected(activeColor) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("camera_eyedropper_apply_btn"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(BuildStudioR.string.world_build_studio_eyedropper_apply_color))
                }
            }
        } else {
            null
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        val twoColumn = LocalAdaptiveDialogSpec.current.twoColumn
        val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        val previewScrollState = rememberScrollState()
        val controlsScrollState = rememberScrollState()
        val singleColumnScrollState = rememberScrollState()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("camera_color_eyedropper_dialog"),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (!hasCameraHardware || !cameraPermissionGranted || cameraError != null) {
                Column(
                    modifier = if (isUnifiedScroll) {
                        Modifier.fillMaxWidth()
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(singleColumnScrollState)
                    },
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    CameraEyedropperFallbackContent(
                        hasCameraHardware = hasCameraHardware,
                        cameraPermissionGranted = cameraPermissionGranted,
                        cameraPermissionDenied = cameraPermissionDenied,
                        cameraError = cameraError,
                        onRequestCameraPermission = onRequestCameraPermission,
                        onFallbackToViewport = onFallbackToViewport,
                        onFallbackToManualPicker = onFallbackToManualPicker,
                        isCameraPermissionPermanentlyDenied = isCameraPermissionPermanentlyDenied,
                        onOpenAppSettings = onOpenAppSettings,
                    )
                }
            } else {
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
                    horizontalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    primaryContent = { paneModifier ->
                        Column(
                            modifier = paneModifier.testTag("camera_eyedropper_viewfinder_pane"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            // Live CameraX viewfinder with center reticle and live averaged swatch ring
                            ThemedSurface(
                                role = ThemedSurfaceRole.TILE,
                                containerColor = contentCs.scrim,
                                shape = LocalLinkpointLook.current.cardShape,
                                allowRuleBorderRouting = false,
                                modifier = Modifier
                                    .align(Alignment.CenterHorizontally)
                                    .viewportBoundedAspectRatio(ratio = 4f / 3f, compactHeightFraction = 0.50f, minHeight = 140.dp)
                                    .testTag("camera_eyedropper_viewfinder"),
                            ) {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    DialogCameraPreview(
                                        onPreviewViewCreated = { previewView = it },
                                        onPreviewViewReleased = { releasedView ->
                                            if (previewView === releasedView) {
                                                previewView = null
                                            }
                                        },
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                    val highContrast = LocalHighContrastEnabled.current || LocalLinkpointLook.current.highContrast
                                    val extra = LocalLinkpoint.current
                                    val outerRingColors = resolveViewportDualToneStrokeColors(
                                        strokeColor = contentCs.scrim,
                                        preferredHalo = extra.reticleHalo,
                                        alternateHalo = contentCs.onSurface,
                                        highContrast = highContrast,
                                        preferredHaloAlpha = 0.85f,
                                        preferredStrokeAlpha = 0.60f,
                                    )
                                    val swatchColor = Color(activeColor.r, activeColor.g, activeColor.b, 1f)
                                    val swatchRingColors = resolveViewportDualToneStrokeColors(
                                        strokeColor = swatchColor,
                                        highContrast = highContrast,
                                    )
                                    val centerDotColors = resolveViewportDualToneStrokeColors(
                                        strokeColor = contentCs.inverseOnSurface,
                                        preferredHalo = extra.reticleHalo,
                                        alternateHalo = contentCs.onSurface,
                                        highContrast = highContrast,
                                    )
                                    Canvas(modifier = Modifier.fillMaxSize()) {
                                        val center = Offset(size.width / 2f, size.height / 2f)
                                        val ringRadius = 26.dp.toPx()
                                        val outerRingRadius = ringRadius + 4.dp.toPx()
                                        val outerStrokeWidth = if (highContrast) 3.5.dp.toPx() else 3.dp.toPx()
                                        val outerHaloWidth = if (highContrast) 5.5.dp.toPx() else 5.dp.toPx()
                                        val swatchStrokeWidth = 6.dp.toPx()
                                        val swatchHaloWidth = if (highContrast) 8.5.dp.toPx() else 8.dp.toPx()
                                        val dotRadius = 3.dp.toPx()
                                        val dotHaloPadding = if (highContrast) 1.75.dp.toPx() else 1.5.dp.toPx()
                                        drawCircle(
                                            color = outerRingColors.halo,
                                            radius = outerRingRadius,
                                            center = center,
                                            style = Stroke(width = outerHaloWidth),
                                        )
                                        drawCircle(
                                            color = outerRingColors.stroke,
                                            radius = outerRingRadius,
                                            center = center,
                                            style = Stroke(width = outerStrokeWidth),
                                        )
                                        drawCircle(
                                            color = swatchRingColors.halo,
                                            radius = ringRadius,
                                            center = center,
                                            style = Stroke(width = swatchHaloWidth),
                                        )
                                        drawCircle(
                                            color = swatchRingColors.stroke,
                                            radius = ringRadius,
                                            center = center,
                                            style = Stroke(width = swatchStrokeWidth),
                                        )
                                        drawCircle(
                                            color = centerDotColors.halo,
                                            radius = dotRadius + dotHaloPadding,
                                            center = center,
                                        )
                                        drawCircle(
                                            color = centerDotColors.stroke,
                                            radius = dotRadius,
                                            center = center,
                                        )
                                    }
                                }
                            }
                        }
                    },
                    secondaryContent = { paneModifier ->
                        Column(
                            modifier = paneModifier.testTag("camera_eyedropper_controls_pane"),
                            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            // Live hex/RGB readout bar
                            ThemedSurface(
                                role = ThemedSurfaceRole.TILE,
                                containerColor = contentCs.surfaceContainerHigh,
                                shape = LocalLinkpointLook.current.cardShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("camera_eyedropper_readout"),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(density.cardPadding),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                                ) {
                                    ThemedSurface(
                                        role = ThemedSurfaceRole.TILE,
                                        containerColor = Color(activeColor.r, activeColor.g, activeColor.b, 1f),
                                        shape = LocalLinkpointLook.current.badgeShape,
                                        borderColor = contentCs.outline,
                                        allowRuleBorderRouting = false,
                                        modifier = Modifier
                                            .size(36.dp)
                                            .testTag("camera_eyedropper_live_swatch"),
                                    ) {}
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = hexLabel,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = contentCs.onSurface,
                                            modifier = Modifier.testTag("camera_eyedropper_hex_readout"),
                                        )
                                        Text(
                                            text = rgbLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = contentCs.onSurfaceVariant,
                                            modifier = Modifier.testTag("camera_eyedropper_rgb_readout"),
                                        )
                                    }
                                }
                            }

                            // Controls: Lock/Freeze, Switch Camera, Torch
                            ThemedFlowActionRow(modifier = Modifier.fillMaxWidth()) {
                                ThemedButton(
                                    onClick = { toggleFreeze() },
                                    variant = if (isFrozen) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .semantics { selected = isFrozen }
                                        .testTag("camera_eyedropper_freeze_btn"),
                                ) {
                                    Icon(
                                        imageVector = if (isFrozen) LinkpointIcons.System.Unlocked else LinkpointIcons.System.Locked,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                    Text(
                                        stringResource(
                                            if (isFrozen) {
                                                BuildStudioR.string.world_build_studio_camera_eyedropper_unfreeze
                                            } else {
                                                BuildStudioR.string.world_build_studio_camera_eyedropper_freeze
                                            },
                                        ),
                                    )
                                }
                                ThemedButton(
                                    onClick = {
                                        if (!useFrontCamera && torchEnabled) {
                                            torchEnabled = false
                                            sessionHandle?.setTorchEnabled(false)
                                        }
                                        useFrontCamera = !useFrontCamera
                                    },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("camera_eyedropper_switch_camera"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Media.CameraSwitch,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                    Text(stringResource(BuildStudioR.string.world_build_studio_camera_eyedropper_switch_camera))
                                }
                                if (sessionHandle?.hasTorch == true && !useFrontCamera) {
                                    ThemedButton(
                                        onClick = {
                                            val nextTorch = !torchEnabled
                                            torchEnabled = nextTorch
                                            sessionHandle?.setTorchEnabled(nextTorch)
                                        },
                                        variant = if (torchEnabled) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .semantics { selected = torchEnabled }
                                            .testTag("camera_eyedropper_torch_btn"),
                                    ) {
                                        Icon(
                                            imageVector = if (torchEnabled) LinkpointIcons.Media.CameraFlash else LinkpointIcons.Status.ScriptsDisabled,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                        Text(stringResource(BuildStudioR.string.world_build_studio_camera_eyedropper_torch))
                                    }
                                }
                            }

                            // Extracted dominant palette chips when frame is frozen
                            if (isFrozen && dominantPalette.isNotEmpty()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("camera_eyedropper_palette_section"),
                                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                                ) {
                                    Text(
                                        text = stringResource(BuildStudioR.string.world_build_studio_camera_eyedropper_palette_title),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = contentCs.onSurfaceVariant,
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                                    ) {
                                        dominantPalette.forEachIndexed { index, swatch ->
                                            val swatchDesc = stringResource(BuildStudioR.string.world_build_studio_eyedropper_swatch_cd, swatch.toHexString())
                                            val swatchInteractionSource = remember { MutableInteractionSource() }
                                            val swatchShape = LocalLinkpointLook.current.tileShape
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                    .clip(swatchShape)
                                                    .themedInteractiveState(
                                                        interactionSource = swatchInteractionSource,
                                                        shape = swatchShape,
                                                    )
                                                    .audioClickable(
                                                        interactionSource = swatchInteractionSource,
                                                        indication = LocalIndication.current,
                                                        role = Role.Button,
                                                    ) {
                                                        onColorSelected(swatch)
                                                    }
                                                    .semantics { contentDescription = swatchDesc }
                                                    .testTag("camera_eyedropper_palette_chip_$index"),
                                            ) {
                                                ThemedSurface(
                                                    role = ThemedSurfaceRole.TILE,
                                                    containerColor = Color(swatch.r, swatch.g, swatch.b, 1f),
                                                    shape = LocalLinkpointLook.current.badgeShape,
                                                    borderColor = contentCs.outline,
                                                    allowRuleBorderRouting = false,
                                                    modifier = Modifier.size(36.dp),
                                                ) {}
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun CameraEyedropperFallbackContent(
    hasCameraHardware: Boolean,
    cameraPermissionGranted: Boolean,
    cameraPermissionDenied: Boolean,
    cameraError: String?,
    onRequestCameraPermission: () -> Unit,
    onFallbackToViewport: (() -> Unit)?,
    onFallbackToManualPicker: (() -> Unit)? = null,
    isCameraPermissionPermanentlyDenied: Boolean = false,
    onOpenAppSettings: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val fallbackMessage = when {
        !hasCameraHardware -> stringResource(BuildStudioR.string.world_build_studio_camera_eyedropper_no_hardware)
        cameraError != null -> cameraError
        cameraPermissionDenied -> stringResource(BuildStudioR.string.world_build_studio_camera_eyedropper_permission_denied)
        else -> stringResource(BuildStudioR.string.world_build_studio_camera_eyedropper_permission_required)
    }

    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainerHigh,
        shape = LocalLinkpointLook.current.cardShape,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("camera_eyedropper_fallback_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = fallbackMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurface,
                modifier = Modifier.testTag("camera_eyedropper_fallback_message"),
            )
            ThemedFlowActionRow(modifier = Modifier.fillMaxWidth()) {
                if (hasCameraHardware && !cameraPermissionGranted && cameraError == null) {
                    if (isCameraPermissionPermanentlyDenied && onOpenAppSettings != null) {
                        ThemedButton(
                            onClick = onOpenAppSettings,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("camera_eyedropper_open_settings_btn"),
                        ) {
                            Text(viewerStringResource("mic_permission_recovery_open_settings", "Open Settings"))
                        }
                    } else {
                        ThemedButton(
                            onClick = onRequestCameraPermission,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("camera_eyedropper_grant_permission_btn"),
                        ) {
                            Text(stringResource(BuildStudioR.string.world_build_studio_camera_eyedropper_grant_permission))
                        }
                    }
                }
                if (onFallbackToViewport != null) {
                    ThemedButton(
                        onClick = onFallbackToViewport,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("camera_eyedropper_fallback_viewport_btn"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Eyedropper,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(BuildStudioR.string.world_build_studio_viewport_eyedropper_label))
                    }
                }
                if (onFallbackToManualPicker != null) {
                    ThemedButton(
                        onClick = onFallbackToManualPicker,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("camera_eyedropper_fallback_manual_btn"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.ThemeStudio,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(BuildStudioR.string.outfits_color_manual_swatch_fallback))
                    }
                }
            }
        }
    }
}
