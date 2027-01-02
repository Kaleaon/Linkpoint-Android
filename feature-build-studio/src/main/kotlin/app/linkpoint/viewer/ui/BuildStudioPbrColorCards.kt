package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedInteractiveState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@Composable
fun BuildStudioPbrColorCards(
    baseR: Float,
    baseG: Float,
    baseB: Float,
    emissiveR: Float,
    emissiveG: Float,
    emissiveB: Float,
    controlsEnabled: Boolean,
    colorSampler: BuildStudioColorSamplerState?,
    onBaseChange: (Float, Float, Float) -> Unit,
    onEmissiveChange: (Float, Float, Float) -> Unit,
    onCommitBase: (FloatArray) -> Unit,
    onCommitEmissive: (FloatArray) -> Unit,
) {
    PbrColorCard(
        title = stringResource(BuildStudioR.string.world_build_studio_pbr_base_color),
        r = baseR,
        g = baseG,
        b = baseB,
        enabled = controlsEnabled,
        onRChange = { onBaseChange(it, baseG, baseB) },
        onGChange = { onBaseChange(baseR, it, baseB) },
        onBChange = { onBaseChange(baseR, baseG, it) },
        onCommit = { onCommitBase(floatArrayOf(baseR, baseG, baseB)) },
        testTagPrefix = "build_pbr_base_color",
        colorTarget = ColorSamplingTarget.LINEAR_PBR,
        colorSampler = colorSampler,
        onApplySampledColor = { rgb ->
            onBaseChange(rgb[0], rgb[1], rgb[2])
            onCommitBase(rgb)
        },
    )
    PbrColorCard(
        title = stringResource(BuildStudioR.string.world_build_studio_pbr_emissive_color),
        r = emissiveR,
        g = emissiveG,
        b = emissiveB,
        enabled = controlsEnabled,
        onRChange = { onEmissiveChange(it, emissiveG, emissiveB) },
        onGChange = { onEmissiveChange(emissiveR, it, emissiveB) },
        onBChange = { onEmissiveChange(emissiveR, emissiveG, it) },
        onCommit = { onCommitEmissive(floatArrayOf(emissiveR, emissiveG, emissiveB)) },
        testTagPrefix = "build_pbr_emissive_color",
        colorTarget = ColorSamplingTarget.LINEAR_PBR,
        colorSampler = colorSampler,
        onApplySampledColor = { rgb ->
            onEmissiveChange(rgb[0], rgb[1], rgb[2])
            onCommitEmissive(rgb)
        },
    )
}

@Composable
fun PbrColorCard(
    title: String,
    r: Float,
    g: Float,
    b: Float,
    enabled: Boolean,
    onRChange: (Float) -> Unit,
    onGChange: (Float) -> Unit,
    onBChange: (Float) -> Unit,
    onCommit: () -> Unit,
    testTagPrefix: String,
    colorTarget: ColorSamplingTarget = ColorSamplingTarget.DISPLAY_SRGB,
    colorSampler: BuildStudioColorSamplerState? = null,
    onApplySampledColor: ((FloatArray) -> Unit)? = null,
    embeddedInAccordion: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val swatchColor = Color(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f), 1f)

    fun applySampledSrgb(srgb: SampledSrgbColor) {
        val converted = BuildStudioColorSamplerLogic.convertForTarget(srgb, colorTarget)
        if (onApplySampledColor != null) {
            onApplySampledColor(converted)
        } else {
            onRChange(converted[0])
            onGChange(converted[1])
            onBChange(converted[2])
            onCommit()
        }
    }

    val cardContent: @Composable (PaddingValues) -> Unit = { contentPadding ->
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            AdaptiveCompactEntityHeader(
                modifier = Modifier.defaultMinSize(minHeight = 36.dp),
                trailingSpacing = density.listSpacing,
                title = {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (enabled) contentCs.onSurface else contentCs.onSurfaceVariant,
                    )
                },
                trailing = {
                    val swatchShape = LocalLinkpointLook.current.swatchShape
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        containerColor = swatchColor,
                        shape = swatchShape,
                        allowRuleBorderRouting = false,
                        enabled = enabled,
                        modifier = Modifier.size(26.dp),
                    ) {}
                    Text(
                        text = stringResource(BuildStudioR.string.world_build_studio_rgb_channels, BuildStudioTextureLogic.channelTo255(r), BuildStudioTextureLogic.channelTo255(g), BuildStudioTextureLogic.channelTo255(b)),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                    )
                },
            )
            if (colorSampler != null) {
                PbrColorEyedropperActionRow(
                    enabled = enabled,
                    colorTarget = colorTarget,
                    colorSampler = colorSampler,
                    testTagPrefix = testTagPrefix,
                    onApplySrgb = ::applySampledSrgb,
                )
            }
            ThemedLabeledSlider(
                label = stringResource(BuildStudioR.string.world_build_studio_pbr_red),
                value = r.coerceIn(0f, 1f),
                onValueChange = onRChange,
                valueRange = 0f..1f,
                enabled = enabled,
                valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                onValueChangeFinished = onCommit,
                modifier = Modifier.testTag("${testTagPrefix}_r"),
            )
            ThemedLabeledSlider(
                label = stringResource(BuildStudioR.string.world_build_studio_pbr_green),
                value = g.coerceIn(0f, 1f),
                onValueChange = onGChange,
                valueRange = 0f..1f,
                enabled = enabled,
                valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                onValueChangeFinished = onCommit,
                modifier = Modifier.testTag("${testTagPrefix}_g"),
            )
            ThemedLabeledSlider(
                label = stringResource(BuildStudioR.string.world_build_studio_pbr_blue),
                value = b.coerceIn(0f, 1f),
                onValueChange = onBChange,
                valueRange = 0f..1f,
                enabled = enabled,
                valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                onValueChangeFinished = onCommit,
                modifier = Modifier.testTag("${testTagPrefix}_b"),
            )
        }
    }
    if (embeddedInAccordion) {
        ThemedAccordionBodyContainer(
            containerColor = cs.surfaceContainerHigh,
            enabled = enabled,
            boxedContentPadding = PaddingValues(density.cardPadding),
            modifier = Modifier.fillMaxWidth().testTag(testTagPrefix),
            content = cardContent,
        )
    } else {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.surfaceContainerHigh,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().testTag(testTagPrefix),
        ) {
            cardContent(
                PaddingValues(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = density.cardPadding,
                    ),
                    vertical = density.cardPadding,
                ),
            )
        }
    }
}

@Composable
private fun PbrColorEyedropperActionRow(
    enabled: Boolean,
    colorTarget: ColorSamplingTarget,
    colorSampler: BuildStudioColorSamplerState,
    testTagPrefix: String,
    onApplySrgb: (SampledSrgbColor) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val viewportDesc = stringResource(BuildStudioR.string.world_build_studio_viewport_eyedropper_cd)
    val cameraDesc = stringResource(BuildStudioR.string.world_build_studio_camera_eyedropper_cd)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("${testTagPrefix}_eyedropper_controls"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        AdaptiveCardActionBar(
            actions = listOf(
                AdaptiveCardButtonAction(
                    label = stringResource(BuildStudioR.string.world_build_studio_viewport_eyedropper_label),
                    onClick = { colorSampler.onRequestViewportSample(colorTarget, onApplySrgb) },
                    enabled = enabled,
                    variant = ThemedButtonVariant.OUTLINED,
                    icon = LinkpointIcons.Action.Eyedropper,
                    modifier = Modifier.semantics { contentDescription = viewportDesc },
                    testTag = "${testTagPrefix}_viewport_eyedropper",
                ),
                AdaptiveCardButtonAction(
                    label = stringResource(BuildStudioR.string.world_build_studio_camera_eyedropper_label),
                    onClick = { colorSampler.onRequestCameraSample(colorTarget, onApplySrgb) },
                    enabled = enabled,
                    variant = ThemedButtonVariant.OUTLINED,
                    icon = LinkpointIcons.Media.CameraSnapshot,
                    modifier = Modifier.semantics { contentDescription = cameraDesc },
                    testTag = "${testTagPrefix}_camera_eyedropper",
                ),
            ),
            strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
            horizontalSpacing = density.listSpacing,
            verticalSpacing = density.listSpacing,
        )
        if (colorSampler.recentSwatches.isNotEmpty()) {
            val stateTokens = rememberThemedControlStateTokens()
            val swatchShape = LocalLinkpointLook.current.tileShape
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .testTag("${testTagPrefix}_recent_swatches"),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                colorSampler.recentSwatches.forEachIndexed { index, swatch ->
                    val swatchDesc = stringResource(BuildStudioR.string.world_build_studio_eyedropper_swatch_cd, swatch.toHexString())
                    val swatchInteractionSource = remember { MutableInteractionSource() }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(swatchShape)
                            .linkpointBringIntoViewOnFocus()
                            .themedInteractiveState(
                                interactionSource = swatchInteractionSource,
                                enabled = enabled,
                                shape = swatchShape,
                                stateTokens = stateTokens,
                            )
                            .audioClickable(
                                interactionSource = swatchInteractionSource,
                                indication = LocalIndication.current,
                                enabled = enabled,
                                role = Role.Button,
                            ) {
                                onApplySrgb(swatch)
                            }
                            .semantics { contentDescription = swatchDesc }
                            .testTag("${testTagPrefix}_recent_swatch_$index"),
                    ) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.TILE,
                            containerColor = if (enabled) {
                                Color(swatch.r, swatch.g, swatch.b, 1f)
                            } else {
                                stateTokens.disabledContainerColor
                            },
                            shape = LocalLinkpointLook.current.badgeShape,
                            borderColor = if (enabled) cs.outline else stateTokens.disabledBorderColor,
                            allowRuleBorderRouting = false,
                            enabled = enabled,
                            modifier = Modifier.size(30.dp),
                        ) {}
                    }
                }
            }
        }
    }
}

private data class ActiveColorSampleRequest(
    val onPicked: (SampledSrgbColor) -> Unit,
)

/**
 * Hosts Build Studio's viewport loupe and live CameraX color eyedropper modals plus the shared
 * session recent-swatch tray, keeping `BuildStudioSheet` concise and lifecycle-safe.
 */
@Composable
fun rememberBuildStudioColorSamplerState(
    onCaptureViewportBitmap: (suspend () -> Bitmap?)?,
    onStatus: (String, Boolean) -> Unit,
    cameraSessionBinder: CameraColorSessionBinder? = null,
    host: ViewerHost? = null,
): BuildStudioColorSamplerState {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val recentSwatches by BuildStudioRecentSwatchSession.swatches.collectAsStateWithLifecycle()
    val viewportUnavailableMsg = stringResource(BuildStudioR.string.world_build_studio_viewport_eyedropper_unavailable)
    val hasCameraHardware = remember(ctx) { hasCameraHardware(ctx) }

    var cameraPermissionGranted by remember(ctx) { mutableStateOf(hasCameraPermission(ctx)) }
    var cameraPermissionDenied by remember { mutableStateOf(false) }
    var cameraPermissionPermanentlyDenied by remember { mutableStateOf(false) }
    var localCameraPermissionRequested by remember { mutableStateOf(false) }
    var activeViewportBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var activeViewportRequest by remember { mutableStateOf<ActiveColorSampleRequest?>(null) }
    var activeCameraRequest by remember { mutableStateOf<ActiveColorSampleRequest?>(null) }
    var pendingCameraRequest by remember { mutableStateOf<ActiveColorSampleRequest?>(null) }
    var captureInFlight by remember { mutableStateOf(false) }

    val hasRequestedCameraPermission: () -> Boolean = { host?.hasRequestedCameraPermission() ?: localCameraPermissionRequested }
    val markCameraPermissionRequested: () -> Unit = {
        localCameraPermissionRequested = true
        host?.markCameraPermissionRequested()
    }
    val cameraPermissionRequester = rememberCameraPermissionRequester(
        reason = CameraPermissionReason.COLOR_EYEDROPPER,
        hasRequestedPermission = hasRequestedCameraPermission,
        markPermissionRequested = markCameraPermissionRequested,
        onGranted = {
            cameraPermissionGranted = true
            cameraPermissionDenied = false
            cameraPermissionPermanentlyDenied = false
            pendingCameraRequest?.let {
                activeCameraRequest = it
                pendingCameraRequest = null
            }
        },
        onDenied = {
            cameraPermissionGranted = false
            cameraPermissionDenied = true
            cameraPermissionPermanentlyDenied = isRuntimePermissionPermanentlyDenied(
                granted = false,
                shouldShowRationale = shouldShowCameraRationale(ctx),
            )
            pendingCameraRequest?.let {
                activeCameraRequest = it
                pendingCameraRequest = null
            }
        },
    )

    DisposableEffect(lifecycleOwner, ctx) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val grantedNow = hasCameraPermission(ctx)
                cameraPermissionGranted = grantedNow
                if (grantedNow) {
                    cameraPermissionDenied = false
                    cameraPermissionPermanentlyDenied = false
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun requestCameraPermissionForEyedropper(pendingRequest: ActiveColorSampleRequest? = null) {
        if (pendingRequest != null) {
            pendingCameraRequest = pendingRequest
        }
        cameraPermissionRequester.request()
    }

    fun closeCameraEyedropper() {
        cameraPermissionRequester.dismissRecovery()
        activeCameraRequest = null
        pendingCameraRequest = null
        cameraPermissionPermanentlyDenied = false
    }

    fun launchViewportCapture(onPicked: (SampledSrgbColor) -> Unit) {
        val capture = onCaptureViewportBitmap
        if (capture == null) {
            onStatus(viewportUnavailableMsg, true)
            return
        }
        if (captureInFlight) return
        captureInFlight = true
        scope.launch {
            try {
                val bmp = try {
                    capture()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (bmp == null || bmp.isRecycled) {
                    onStatus(viewportUnavailableMsg, true)
                } else {
                    activeViewportBitmap = bmp
                    activeViewportRequest = ActiveColorSampleRequest(onPicked = onPicked)
                }
            } finally {
                captureInFlight = false
            }
        }
    }

    fun launchCameraEyedropper(onPicked: (SampledSrgbColor) -> Unit) {
        val currentlyGranted = cameraPermissionRequester.hasPermission()
        cameraPermissionGranted = currentlyGranted
        val request = ActiveColorSampleRequest(onPicked = onPicked)
        if (!hasCameraHardware || currentlyGranted) {
            if (currentlyGranted) {
                cameraPermissionDenied = false
                cameraPermissionPermanentlyDenied = false
            }
            activeCameraRequest = request
        } else {
            cameraPermissionPermanentlyDenied = false
            requestCameraPermissionForEyedropper(request)
        }
    }

    val viewportBmp = activeViewportBitmap
    val viewportReq = activeViewportRequest
    if (viewportBmp != null && viewportReq != null) {
        ViewportColorLoupeDialog(
            snapshotBitmap = viewportBmp,
            onColorSelected = { srgb ->
                BuildStudioRecentSwatchSession.record(srgb)
                viewportReq.onPicked(srgb)
                activeViewportRequest = null
                activeViewportBitmap = null
            },
            onDismiss = {
                activeViewportRequest = null
                activeViewportBitmap = null
            },
            recycleOnDispose = true,
        )
    }

    val cameraReq = activeCameraRequest
    if (cameraReq != null) {
        CameraColorEyedropperDialog(
            hasCameraHardware = hasCameraHardware,
            cameraPermissionGranted = cameraPermissionGranted,
            cameraPermissionDenied = cameraPermissionDenied,
            onRequestCameraPermission = { requestCameraPermissionForEyedropper() },
            onColorSelected = { srgb ->
                BuildStudioRecentSwatchSession.record(srgb)
                cameraReq.onPicked(srgb)
                closeCameraEyedropper()
            },
            onDismiss = ::closeCameraEyedropper,
            onFallbackToViewport = onCaptureViewportBitmap?.let {
                {
                    val callback = cameraReq.onPicked
                    closeCameraEyedropper()
                    launchViewportCapture(callback)
                }
            },
            cameraSessionBinder = cameraSessionBinder,
            isCameraPermissionPermanentlyDenied = cameraPermissionPermanentlyDenied,
            onOpenAppSettings = {
                cameraPermissionRequester.dismissRecovery()
                val _ = launchAppDetailsSettings(ctx)
            },
        )
    }

    return remember(recentSwatches, onCaptureViewportBitmap) {
        BuildStudioColorSamplerState(
            recentSwatches = recentSwatches,
            canSampleViewport = onCaptureViewportBitmap != null,
            onRequestViewportSample = { _, onPicked -> launchViewportCapture(onPicked) },
            onRequestCameraSample = { _, onPicked -> launchCameraEyedropper(onPicked) },
            onRecordRecentSwatch = { srgb -> BuildStudioRecentSwatchSession.record(srgb) },
        )
    }
}
