package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookComparisonState
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.LiveSplitWipeAvailability
import app.linkpoint.core.scene.LiveSplitWipeFallbackReason
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.clearPinnedReferenceLook
import app.linkpoint.viewer.pinCurrentLookAsReference
import app.linkpoint.viewer.setCinematicLookBypass
import app.linkpoint.viewer.setCinematicLookSplitRatio
import app.linkpoint.viewer.setCinematicLookSplitWipeEnabled
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.viewportDualToneStrokeColors
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.LinkpointUiAudio
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.SliderHapticTracker
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.hairlineChipTabUnderline
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveHairlineChipTabTokens
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.world.DisplayPowerTelemetry
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotFramingMode
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

private const val SPLIT_KEYBOARD_STEP = 0.05f
internal val SPLIT_WIPE_HANDLE_EXCLUSION_MAX_HALF_HEIGHT = 48.dp
private val SPLIT_WIPE_HANDLE_ORB_SIZE = 32.dp
private val SPLIT_WIPE_HANDLE_VERTICAL_PADDING = 8.dp
private const val SPLIT_WIPE_RATIO_EPSILON = 1e-4f

internal data class SplitWipeLocalHingeBandPx(
    val startPx: Float,
    val endPx: Float,
    val leadingPaneSizePx: Float,
    val trailingPaneSizePx: Float,
)

internal fun resolveSplitWipeLocalHingeBandPx(
    posture: WindowPostureState,
    containerSizePx: Float,
    containerOriginPx: Float,
    density: Float,
): SplitWipeLocalHingeBandPx? {
    if (!containerSizePx.isFinite() || containerSizePx <= 0f) return null
    val bounds = posture.hingeBoundsPx ?: return null
    val safeOrigin = if (containerOriginPx.isFinite()) containerOriginPx else 0f
    val safeDensity = if (density.isFinite()) density.coerceAtLeast(0f) else 0f
    val minHingeGapPx = resolveMinHingeGapDp(posture) * safeDensity
    val geometry = when {
        posture.isBook -> computeHingeSplitGeometry(
            containerOriginPx = safeOrigin,
            containerSizePx = containerSizePx,
            hingeStartPx = bounds.left.toFloat(),
            hingeEndPx = bounds.right.toFloat(),
            minHingeGapPx = minHingeGapPx,
        )

        posture.isTabletop -> computeHingeSplitGeometry(
            containerOriginPx = safeOrigin,
            containerSizePx = containerSizePx,
            hingeStartPx = bounds.top.toFloat(),
            hingeEndPx = bounds.bottom.toFloat(),
            minHingeGapPx = minHingeGapPx,
        )

        else -> null
    } ?: return null

    return SplitWipeLocalHingeBandPx(
        startPx = geometry.leadingSizePx,
        endPx = geometry.leadingSizePx + geometry.hingeGapPx,
        leadingPaneSizePx = geometry.leadingSizePx,
        trailingPaneSizePx = geometry.trailingSizePx,
    )
}

internal fun resolveSplitWipeHandleCenterYPx(
    containerHeightPx: Float,
    posture: WindowPostureState,
    density: Float,
    containerOriginYPx: Float = 0f,
    handleOrbSizePx: Float = SPLIT_WIPE_HANDLE_ORB_SIZE.value * density,
    handleVerticalPaddingPx: Float = SPLIT_WIPE_HANDLE_VERTICAL_PADDING.value * density,
): Float {
    if (!containerHeightPx.isFinite() || containerHeightPx <= 0f) return 0f
    val defaultCenterY = containerHeightPx * 0.5f
    if (!posture.isTabletop) return defaultCenterY
    val hingeBand = resolveSplitWipeLocalHingeBandPx(
        posture = posture,
        containerSizePx = containerHeightPx,
        containerOriginPx = containerOriginYPx,
        density = density,
    ) ?: return defaultCenterY

    val safeOrbSizePx = if (handleOrbSizePx.isFinite()) handleOrbSizePx.coerceAtLeast(0f) else 0f
    val safePaddingPx = if (handleVerticalPaddingPx.isFinite()) handleVerticalPaddingPx.coerceAtLeast(0f) else 0f
    val minRequiredUpperHeightPx = safeOrbSizePx + safePaddingPx * 2f
    val upperPaneHeightPx = hingeBand.leadingPaneSizePx
    val lowerPaneHeightPx = hingeBand.trailingPaneSizePx

    val resolvedCenterY = when {
        upperPaneHeightPx >= minRequiredUpperHeightPx -> upperPaneHeightPx * 0.5f
        lowerPaneHeightPx > upperPaneHeightPx -> hingeBand.endPx + lowerPaneHeightPx * 0.5f
        else -> upperPaneHeightPx * 0.5f
    }
    return resolvedCenterY.coerceIn(0f, containerHeightPx)
}

internal fun resolveHingeSafeSplitRatio(
    splitRatio: Float,
    containerWidthPx: Float,
    posture: WindowPostureState,
    density: Float,
    containerOriginXPx: Float = 0f,
    handleStripWidthPx: Float = 48f * density,
    preferredDirection: Int = 0,
): Float {
    val clampedRatio = CinematicLook.clampSplitRatio(splitRatio)
    if (!posture.isBook || !containerWidthPx.isFinite() || containerWidthPx <= 0f) {
        return clampedRatio
    }
    val hingeBand = resolveSplitWipeLocalHingeBandPx(
        posture = posture,
        containerSizePx = containerWidthPx,
        containerOriginPx = containerOriginXPx,
        density = density,
    ) ?: return clampedRatio

    val halfStripPx = if (handleStripWidthPx.isFinite()) {
        handleStripWidthPx.coerceAtLeast(0f) * 0.5f
    } else {
        0f
    }
    val safeLeftCenterPx = floor(hingeBand.startPx - halfStripPx)
    val safeRightCenterPx = ceil(hingeBand.endPx + halfStripPx)
    val currentCenterPx = containerWidthPx * clampedRatio

    if (currentCenterPx <= safeLeftCenterPx || currentCenterPx >= safeRightCenterPx) {
        return clampedRatio
    }

    val minPx = containerWidthPx * CinematicLook.MIN_SPLIT_WIPE_RATIO
    val maxPx = containerWidthPx * CinematicLook.MAX_SPLIT_WIPE_RATIO
    val leftValid = safeLeftCenterPx >= minPx
    val rightValid = safeRightCenterPx <= maxPx
    val leftRatio = CinematicLook.clampSplitRatio(safeLeftCenterPx / containerWidthPx)
    val rightRatio = CinematicLook.clampSplitRatio(safeRightCenterPx / containerWidthPx)

    return when {
        preferredDirection < 0 -> when {
            leftValid -> leftRatio
            rightValid -> rightRatio
            else -> clampedRatio
        }

        preferredDirection > 0 -> when {
            rightValid -> rightRatio
            leftValid -> leftRatio
            else -> clampedRatio
        }

        leftValid && rightValid -> {
            val distLeft = currentCenterPx - safeLeftCenterPx
            val distRight = safeRightCenterPx - currentCenterPx
            if (distLeft <= distRight) leftRatio else rightRatio
        }

        leftValid -> leftRatio

        rightValid -> rightRatio

        else -> clampedRatio
    }
}

internal fun computeSplitWipeHandleExclusionRect(
    stripSize: IntSize,
    maxVerticalHalfSpanPx: Float,
    centerYPx: Float = stripSize.height * 0.5f,
): Rect {
    if (stripSize.width <= 0 || stripSize.height <= 0 || !maxVerticalHalfSpanPx.isFinite() || maxVerticalHalfSpanPx <= 0f) {
        return Rect.Zero
    }
    val width = stripSize.width.toFloat()
    val height = stripSize.height.toFloat()
    val resolvedCenterY = if (centerYPx.isFinite()) {
        centerYPx.coerceIn(0f, height)
    } else {
        height * 0.5f
    }
    val top = (resolvedCenterY - maxVerticalHalfSpanPx).coerceIn(0f, height)
    val bottom = (resolvedCenterY + maxVerticalHalfSpanPx).coerceIn(0f, height)
    if (bottom <= top) {
        return Rect.Zero
    }
    return Rect(left = 0f, top = top, right = width, bottom = bottom)
}

/**
 * Compact A/B comparison controls placed beside `Reset Look` in `PhototoolsDrawer`'s Look tab:
 * - Press-and-hold `Compare` (instant neutral/reference A bypass without altering sliders).
 * - `Split` toggle for live dual-viewport split-wipe (auto-disabled with an explanatory note
 *   under battery saver, thermal throttling, stereo preview, or GLES fallback).
 * - `Pin A` / `Clear A` to compare two look presets side by side.
 */
@Composable
internal fun PhototoolsLookCompareBar(
    comparison: CinematicLookComparisonState,
    compareEnabled: Boolean,
    liveSplitAvailability: LiveSplitWipeAvailability,
    onBypassChange: (Boolean) -> Unit,
    onSplitWipeToggle: (Boolean) -> Unit,
    onTogglePinReference: () -> Unit,
    onResetLook: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val currentBypass by rememberUpdatedState(comparison.bypassActive)
    val currentOnBypassChange by rememberUpdatedState(onBypassChange)

    DisposableEffect(Unit) {
        onDispose {
            if (currentBypass) {
                currentOnBypassChange(false)
            }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        ThemedFlowActionRow(
            horizontalSpacing = densityTokens.listSpacing,
            verticalSpacing = densityTokens.listSpacing,
        ) {
            PressAndHoldCompareChip(
                active = comparison.bypassActive,
                enabled = compareEnabled,
                onBypassChange = onBypassChange,
                modifier = Modifier.testTag("phototools_compare_hold"),
            )
            val splitActive = liveSplitAvailability.available && comparison.splitWipeEnabled
            ThemedChip(
                label = stringResource(R.string.phototools_split_compare),
                icon = LinkpointIcons.Action.Compare,
                checked = splitActive,
                enabled = liveSplitAvailability.available,
                contentDescription = stringResource(R.string.phototools_split_compare_cd),
                onClick = { onSplitWipeToggle(!comparison.splitWipeEnabled) },
                modifier = Modifier.testTag("phototools_split_compare"),
            )
            val hasPinnedReference = comparison.referenceLook != null
            ThemedChip(
                label = stringResource(
                    if (hasPinnedReference) {
                        R.string.phototools_clear_reference_a
                    } else {
                        R.string.phototools_pin_reference_a
                    },
                ),
                icon = LinkpointIcons.Action.Pin,
                checked = hasPinnedReference,
                enabled = compareEnabled,
                contentDescription = stringResource(
                    if (hasPinnedReference) {
                        R.string.phototools_clear_reference_a_cd
                    } else {
                        R.string.phototools_pin_reference_a_cd
                    },
                ),
                onClick = onTogglePinReference,
                modifier = Modifier.testTag("phototools_pin_reference_a"),
            )
            ThemedChip(
                label = stringResource(R.string.world_phototools_reset_look),
                icon = LinkpointIcons.Action.Restart,
                role = Role.Button,
                onClick = onResetLook,
                modifier = Modifier.testTag("phototools_reset_cinematic"),
            )
        }

        val fallbackNote = when (liveSplitAvailability.fallbackReason) {
            LiveSplitWipeFallbackReason.BATTERY_SAVER -> {
                stringResource(R.string.phototools_split_fallback_battery)
            }

            LiveSplitWipeFallbackReason.THERMAL_THROTTLING -> {
                stringResource(R.string.phototools_split_fallback_thermal)
            }

            LiveSplitWipeFallbackReason.STEREO_PREVIEW -> {
                stringResource(R.string.phototools_split_fallback_stereo)
            }

            LiveSplitWipeFallbackReason.GLES_BACKEND -> {
                stringResource(R.string.phototools_split_fallback_gles)
            }

            LiveSplitWipeFallbackReason.POST_PROCESSING_UNSUPPORTED -> {
                stringResource(R.string.phototools_split_fallback_post_processing)
            }

            LiveSplitWipeFallbackReason.CONSTRAINED_DEVICE -> {
                stringResource(R.string.phototools_split_fallback_constrained_device)
            }

            LiveSplitWipeFallbackReason.GPU_OVERLOADED -> {
                stringResource(R.string.phototools_split_fallback_gpu_overload)
            }

            LiveSplitWipeFallbackReason.PANORAMA_CAPTURE,
            null,
            -> null
        }
        if (fallbackNote != null) {
            Text(
                text = fallbackNote,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("phototools_split_fallback_note"),
            )
        }
    }
}

@Composable
private fun PressAndHoldCompareChip(
    active: Boolean,
    enabled: Boolean,
    onBypassChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val stateTokens = rememberThemedControlStateTokens()
    val hairlineTokens = if (!look.chipsEnabled) {
        resolveHairlineChipTabTokens(
            selected = active,
            enabled = enabled,
            look = look,
            colorScheme = cs,
            stateTokens = stateTokens,
        )
    } else {
        null
    }
    val shape = hairlineTokens?.shape ?: look.chipShape
    val label = stringResource(R.string.phototools_compare_hold)
    val cd = stringResource(R.string.phototools_compare_hold_cd)
    val stateDesc = stringResource(
        if (active) {
            R.string.phototools_compare_hold_active_state
        } else {
            R.string.phototools_compare_hold_inactive_state
        },
    )
    val currentActive by rememberUpdatedState(active)
    val currentOnBypassChange by rememberUpdatedState(onBypassChange)
    val performUiAudio = rememberUiAudioPerformer()
    val currentPerformUiAudio by rememberUpdatedState(performUiAudio)

    val interactiveModifier = modifier
        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
        .linkpointFocusable(shape = shape, enabled = enabled)
        .onKeyEvent { event ->
            if (!enabled) return@onKeyEvent false
            if (
                event.key == Key.Spacebar ||
                event.key == Key.Enter ||
                event.key == Key.DirectionCenter ||
                event.key == Key.NumPadEnter
            ) {
                when (event.type) {
                    KeyEventType.KeyDown -> {
                        if (!currentActive) {
                            LinkpointUiAudio.performToggle(currentPerformUiAudio, true)
                        }
                        currentOnBypassChange(true)
                        true
                    }

                    KeyEventType.KeyUp -> {
                        if (currentActive) {
                            LinkpointUiAudio.performToggle(currentPerformUiAudio, false)
                        }
                        currentOnBypassChange(false)
                        true
                    }

                    else -> false
                }
            } else {
                false
            }
        }
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            detectTapGestures(
                onPress = {
                    LinkpointUiAudio.performToggle(currentPerformUiAudio, true)
                    currentOnBypassChange(true)
                    try {
                        tryAwaitRelease()
                    } finally {
                        LinkpointUiAudio.performToggle(currentPerformUiAudio, false)
                        currentOnBypassChange(false)
                    }
                },
            )
        }
        .semantics(mergeDescendants = true) {
            role = Role.Button
            contentDescription = cd
            stateDescription = stateDesc
            if (enabled) {
                onClick(label = cd) {
                    val nextActive = !currentActive
                    LinkpointUiAudio.performToggle(currentPerformUiAudio, nextActive)
                    currentOnBypassChange(nextActive)
                    true
                }
            }
        }

    if (hairlineTokens != null) {
        Box(
            modifier = interactiveModifier
                .clip(hairlineTokens.shape)
                .background(hairlineTokens.containerColor)
                .hairlineChipTabUnderline(hairlineTokens),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalContentColor provides hairlineTokens.contentColor) {
                Row(
                    modifier = Modifier.padding(
                        horizontal = look.densityTokens.menuItemHorizontalPadding,
                        vertical = look.densityTokens.controlVerticalPadding,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.VisibilityOn,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        return
    }

    val bgColor = when {
        !enabled -> stateTokens.hudDisabledContainerColor
        active -> cs.primaryContainer
        else -> cs.surfaceContainerHigh
    }
    val fgColor = when {
        !enabled -> stateTokens.hudDisabledContentColor
        active -> cs.onPrimaryContainer
        else -> cs.onSurface
    }
    val borderColor = when {
        !enabled -> stateTokens.hudDisabledBorderColor
        active -> cs.primary
        else -> cs.outlineVariant
    }

    ThemedViewportOverlay(
        modifier = interactiveModifier,
        shape = shape,
        containerColor = bgColor,
        contentColor = fgColor,
        borderColor = borderColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.VisibilityOn,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Non-destructive live split-wipe divider overlay drawn over `WorldSurfaceView`.
 * Only the `48.dp` handle strip intercepts horizontal drags so camera orbit and pinch-to-zoom
 * gestures keep working everywhere else on the 3D viewport.
 */
@Composable
internal fun ViewportLookCompareOverlay(
    visible: Boolean,
    splitRatio: Float,
    beforeLabel: String?,
    onSplitRatioChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    badgeInsetModifier: Modifier = Modifier,
) {
    if (!visible) return
    val shellOverlayInsets = LocalShellOverlayInsets.current
    val topLeadingClearance = LocalShellTopLeadingClearance.current
    val topCenterClearance = LocalShellTopCenterClearance.current
    val density = LocalDensity.current
    val topSafeAreaInsetDp = if (shellOverlayInsets.calculateTopPadding() <= 0.dp) {
        with(density) { WindowInsets.safeDrawing.getTop(this).toDp() }
    } else {
        0.dp
    }
    val leadingBadgeExtraTopPadding = topLeadingClearance.resolveUnconsumedTopClearanceDp(
        topSafeAreaInsetDp = topSafeAreaInsetDp,
    )
    val centerClearanceExtraTopPadding = topCenterClearance.resolveUnconsumedTopClearanceDp(
        topSafeAreaInsetDp = topSafeAreaInsetDp,
    )
    HingeSafeOverlayFrame(
        verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
        horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
        paneContentAlignment = Alignment.Center,
        paneTestTag = "viewport_look_compare_hinge_pane",
        modifier = modifier.fillMaxSize(),
    ) {
        SplitWipeDividerChrome(
            splitRatio = splitRatio,
            beforeLabel = beforeLabel ?: stringResource(R.string.phototools_compare_before_badge),
            afterLabel = stringResource(R.string.phototools_compare_after_badge),
            onSplitRatioChange = onSplitRatioChange,
            overlayTestTag = "viewport_look_compare_overlay",
            handleTestTag = "viewport_look_compare_handle",
            beforeBadgeTestTag = "viewport_look_compare_before_badge",
            afterBadgeTestTag = "viewport_look_compare_after_badge",
            modifier = Modifier.fillMaxSize(),
            badgeInsetModifier = Modifier
                .worldHudOverlayInsetPadding(shellOverlayInsets)
                .then(badgeInsetModifier),
            leadingBadgeExtraTopPadding = leadingBadgeExtraTopPadding,
            centerClearanceExtraTopPadding = centerClearanceExtraTopPadding,
            centerClearanceOccupiedWidthDp = if (centerClearanceExtraTopPadding > 0.dp) {
                topCenterClearance.occupiedWidthDp
            } else {
                0.dp
            },
            centerClearanceStartOffsetDp = if (centerClearanceExtraTopPadding > 0.dp) {
                topCenterClearance.contentStartOffsetDp
            } else {
                0.dp
            },
        )
    }
}

/**
 * Interactive before/after split-wipe curtain for `SnapshotPreviewSheet`.
 * Renders [afterBitmap] across the full card and clips [beforeBitmap] to the left of [splitRatio].
 * Exported files always use [afterBitmap] (the graded snapshot).
 */
@Composable
internal fun SnapshotPreviewSplitCurtain(
    beforeBitmap: Bitmap,
    afterBitmap: Bitmap,
    contentScale: ContentScale,
    splitRatio: Float,
    beforeLabel: String?,
    onSplitRatioChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val clampedRatio = CinematicLook.clampSplitRatio(splitRatio)
    Box(modifier = modifier.fillMaxSize()) {
        Image(
            bitmap = afterBitmap.asImageBitmap(),
            contentDescription = stringResource(R.string.snapshot_preview_image_cd),
            contentScale = contentScale,
            modifier = Modifier
                .fillMaxSize()
                .testTag("snapshot_preview_image"),
        )
        Image(
            bitmap = beforeBitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = contentScale,
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    val splitPx = (size.width * clampedRatio).coerceIn(0f, size.width)
                    clipRect(left = 0f, top = 0f, right = splitPx, bottom = size.height) {
                        this@drawWithContent.drawContent()
                    }
                }
                .testTag("snapshot_preview_before_image"),
        )
        SplitWipeDividerChrome(
            splitRatio = clampedRatio,
            beforeLabel = beforeLabel ?: stringResource(R.string.phototools_compare_before_badge),
            afterLabel = stringResource(R.string.phototools_compare_after_badge),
            onSplitRatioChange = onSplitRatioChange,
            overlayTestTag = "snapshot_preview_split_overlay",
            handleTestTag = "snapshot_preview_split_handle",
            beforeBadgeTestTag = "snapshot_preview_before_badge",
            afterBadgeTestTag = "snapshot_preview_after_badge",
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun SplitWipeDividerChrome(
    splitRatio: Float,
    beforeLabel: String,
    afterLabel: String,
    onSplitRatioChange: (Float) -> Unit,
    overlayTestTag: String,
    handleTestTag: String,
    beforeBadgeTestTag: String,
    afterBadgeTestTag: String,
    modifier: Modifier = Modifier,
    badgeInsetModifier: Modifier = Modifier,
    leadingBadgeExtraTopPadding: Dp = 0.dp,
    centerClearanceExtraTopPadding: Dp = 0.dp,
    centerClearanceOccupiedWidthDp: Dp = 0.dp,
    centerClearanceStartOffsetDp: Dp = 0.dp,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val posture = LocalWindowPosture.current
    var overlayOriginInWindow by remember { mutableStateOf<IntOffset?>(null) }
    val clampedRatio = CinematicLook.clampSplitRatio(splitRatio)
    val splitRange = CinematicLook.MIN_SPLIT_WIPE_RATIO..CinematicLook.MAX_SPLIT_WIPE_RATIO
    val currentRatio by rememberUpdatedState(clampedRatio)
    val currentOnSplitRatioChange by rememberUpdatedState(onSplitRatioChange)
    val currentPosture by rememberUpdatedState(posture)
    val currentOverlayOriginInWindow by rememberUpdatedState(overlayOriginInWindow)
    val performUiAudio = rememberUiAudioPerformer()
    val currentPerformUiAudio by rememberUpdatedState(performUiAudio)
    val hapticTracker = remember {
        SliderHapticTracker(
            initialValue = clampedRatio,
            valueRange = splitRange,
            steps = 0,
        )
    }
    SideEffect {
        hapticTracker.sync(clampedRatio, splitRange, 0)
    }

    fun dispatchUserSplitRatioChange(targetRatio: Float) {
        val next = CinematicLook.clampSplitRatio(targetRatio)
        if (hapticTracker.onUserValueChange(next, splitRange, 0)) {
            currentPerformUiAudio(UiInteractionSound.SLIDER_DETENT)
        }
        currentOnSplitRatioChange(next)
    }
    val dividerCd = stringResource(R.string.phototools_compare_divider_cd)
    val percentBefore = (clampedRatio * 100f).roundToInt()
    val dividerState = stringResource(R.string.phototools_compare_divider_state, percentBefore)

    BoxWithConstraints(
        modifier = modifier
            .onGloballyPositioned { coords ->
                val pos = coords.positionInWindow()
                val nextOrigin = IntOffset(pos.x.roundToInt(), pos.y.roundToInt())
                if (overlayOriginInWindow != nextOrigin) {
                    overlayOriginInWindow = nextOrigin
                }
            }
            .testTag(overlayTestTag),
        contentAlignment = AbsoluteAlignment.TopLeft,
    ) {
        val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val heightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val splitXPx = (widthPx * clampedRatio).roundToInt()
        val handleStripWidthPx = with(density) { 48.dp.roundToPx() }
        val handleOrbSizePx = with(density) { SPLIT_WIPE_HANDLE_ORB_SIZE.toPx() }
        val handleVerticalPaddingPx = with(density) { SPLIT_WIPE_HANDLE_VERTICAL_PADDING.toPx() }
        val maxHandleExclusionHalfHeightPx = with(density) {
            SPLIT_WIPE_HANDLE_EXCLUSION_MAX_HALF_HEIGHT.toPx()
        }
        val scrimHalfWidthPx = with(density) { 2.dp.roundToPx() }
        val lineHalfWidthPx = with(density) { 1.dp.roundToPx() }
        val currentHandleStripWidthPx by rememberUpdatedState(handleStripWidthPx.toFloat())
        val currentDensity by rememberUpdatedState(density.density)
        val handleCenterYPx = resolveSplitWipeHandleCenterYPx(
            containerHeightPx = heightPx,
            posture = posture,
            density = density.density,
            containerOriginYPx = overlayOriginInWindow?.y?.toFloat() ?: 0f,
            handleOrbSizePx = handleOrbSizePx,
            handleVerticalPaddingPx = handleVerticalPaddingPx,
        )

        val overlayOriginX = overlayOriginInWindow?.x
        LaunchedEffect(posture, widthPx, overlayOriginX, handleStripWidthPx, density.density) {
            val origin = overlayOriginInWindow ?: return@LaunchedEffect
            if (!posture.isBook) return@LaunchedEffect
            val safeRatio = resolveHingeSafeSplitRatio(
                splitRatio = currentRatio,
                containerWidthPx = widthPx,
                posture = posture,
                density = density.density,
                containerOriginXPx = origin.x.toFloat(),
                handleStripWidthPx = handleStripWidthPx.toFloat(),
            )
            if (abs(safeRatio - currentRatio) > SPLIT_WIPE_RATIO_EPSILON) {
                currentOnSplitRatioChange(safeRatio)
            }
        }

        // Non-touch-intercepting Before / After badges pinned near the physical top-left / top-right corners
        // to match the physical left-to-right clipRect and Filament sub-viewport geometry in RTL locales.
        val badgeApproxWidthPx = with(density) { 120.dp.toPx() }
        val badgeEdgeMarginPx = with(density) { 8.dp.toPx() }
        val centerClearanceExtraTopPx = with(density) { centerClearanceExtraTopPadding.toPx() }
        val centerClearanceOccupiedWidthPx = with(density) { centerClearanceOccupiedWidthDp.toPx() }
        val centerClearanceStartOffsetPx = with(density) { centerClearanceStartOffsetDp.toPx() }
        val beforeBadgeCenterClearanceDp = with(density) {
            resolveRegionalTopCenterExclusionClampPx(
                baseSafeTopPx = 0f,
                overlayLeftPx = badgeEdgeMarginPx,
                overlayRightPx = badgeEdgeMarginPx + badgeApproxWidthPx,
                containerWidthPx = widthPx,
                centerOccupiedWidthPx = centerClearanceOccupiedWidthPx,
                centerClearanceTopPx = centerClearanceExtraTopPx,
                contentStartOffsetPx = centerClearanceStartOffsetPx,
                layoutDirection = layoutDirection,
            ).toDp()
        }
        val afterBadgeCenterClearanceDp = with(density) {
            resolveRegionalTopCenterExclusionClampPx(
                baseSafeTopPx = 0f,
                overlayLeftPx = (widthPx - badgeEdgeMarginPx - badgeApproxWidthPx).coerceAtLeast(0f),
                overlayRightPx = (widthPx - badgeEdgeMarginPx).coerceAtLeast(0f),
                containerWidthPx = widthPx,
                centerOccupiedWidthPx = centerClearanceOccupiedWidthPx,
                centerClearanceTopPx = centerClearanceExtraTopPx,
                contentStartOffsetPx = centerClearanceStartOffsetPx,
                layoutDirection = layoutDirection,
            ).toDp()
        }
        val beforeBadgeExtraTopPadding = maxOf(
            if (layoutDirection == LayoutDirection.Ltr) leadingBadgeExtraTopPadding else 0.dp,
            beforeBadgeCenterClearanceDp,
        )
        val afterBadgeExtraTopPadding = maxOf(
            if (layoutDirection == LayoutDirection.Rtl) leadingBadgeExtraTopPadding else 0.dp,
            afterBadgeCenterClearanceDp,
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(badgeInsetModifier),
            contentAlignment = AbsoluteAlignment.TopLeft,
        ) {
            SplitBadgePill(
                text = beforeLabel,
                modifier = Modifier
                    .align(AbsoluteAlignment.TopLeft)
                    .padding(top = beforeBadgeExtraTopPadding)
                    .padding(LocalLinkpointDensity.current.compactSpacing)
                    .testTag(beforeBadgeTestTag),
            )
            SplitBadgePill(
                text = afterLabel,
                modifier = Modifier
                    .align(AbsoluteAlignment.TopRight)
                    .padding(top = afterBadgeExtraTopPadding)
                    .padding(LocalLinkpointDensity.current.compactSpacing)
                    .testTag(afterBadgeTestTag),
            )
        }

        // Vertical divider line with luminance-opposing halo for legibility over dark and bright scenes.
        val dividerColors = cs.viewportDualToneStrokeColors(
            strokeColor = cs.inverseOnSurface,
            look = look,
            extra = LocalLinkpoint.current,
            preferredHaloAlpha = 0.80f,
            preferredStrokeAlpha = if (look.hudOverlaySurfaceAlpha >= 1f) 1f else 0.92f,
        )
        Box(
            modifier = Modifier
                .align(AbsoluteAlignment.TopLeft)
                .fillMaxHeight()
                .width(4.dp)
                .absoluteOffset { IntOffset(splitXPx - scrimHalfWidthPx, 0) }
                .background(dividerColors.halo),
        )
        Box(
            modifier = Modifier
                .align(AbsoluteAlignment.TopLeft)
                .fillMaxHeight()
                .width(2.dp)
                .absoluteOffset { IntOffset(splitXPx - lineHalfWidthPx, 0) }
                .background(dividerColors.stroke),
        )

        // Dedicated 48dp touch strip centered on the split line so drags move the seam
        // without blocking camera orbit or pinch-to-zoom outside the strip.
        val snapRatioClearOfBookHinge: (Float, Int) -> Float = { targetRatio, preferredDirection ->
            resolveHingeSafeSplitRatio(
                splitRatio = targetRatio,
                containerWidthPx = widthPx,
                posture = currentPosture,
                density = currentDensity,
                containerOriginXPx = currentOverlayOriginInWindow?.x?.toFloat() ?: 0f,
                handleStripWidthPx = currentHandleStripWidthPx,
                preferredDirection = preferredDirection,
            )
        }

        Box(
            modifier = Modifier
                .align(AbsoluteAlignment.TopLeft)
                .fillMaxHeight()
                .width(48.dp)
                .absoluteOffset { IntOffset(splitXPx - handleStripWidthPx / 2, 0) }
                .systemGestureExclusion { layoutCoordinates ->
                    computeSplitWipeHandleExclusionRect(
                        stripSize = layoutCoordinates.size,
                        maxVerticalHalfSpanPx = maxHandleExclusionHalfHeightPx,
                        centerYPx = handleCenterYPx,
                    )
                }
                .linkpointDpadCapture(
                    shape = RectangleShape,
                    baseStateDescription = dividerState,
                    onCapturedKeyEvent = { event ->
                        if (event.type != KeyEventType.KeyDown) return@linkpointDpadCapture false
                        when (event.key) {
                            Key.DirectionLeft -> {
                                val nextRatio = snapRatioClearOfBookHinge(currentRatio - SPLIT_KEYBOARD_STEP, -1)
                                dispatchUserSplitRatioChange(nextRatio)
                                true
                            }

                            Key.DirectionRight -> {
                                val nextRatio = snapRatioClearOfBookHinge(currentRatio + SPLIT_KEYBOARD_STEP, 1)
                                dispatchUserSplitRatioChange(nextRatio)
                                true
                            }

                            else -> false
                        }
                    },
                )
                .pointerInput(widthPx) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val safeRatio = snapRatioClearOfBookHinge(currentRatio, 0)
                            if (abs(safeRatio - currentRatio) > SPLIT_WIPE_RATIO_EPSILON) {
                                dispatchUserSplitRatioChange(safeRatio)
                            }
                        },
                        onDragCancel = {
                            val safeRatio = snapRatioClearOfBookHinge(currentRatio, 0)
                            if (abs(safeRatio - currentRatio) > SPLIT_WIPE_RATIO_EPSILON) {
                                dispatchUserSplitRatioChange(safeRatio)
                            }
                        },
                    ) { change, dragAmount ->
                        change.consume()
                        dispatchUserSplitRatioChange(currentRatio + dragAmount / widthPx)
                    }
                }
                .semantics {
                    contentDescription = dividerCd
                    stateDescription = dividerState
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        current = clampedRatio,
                        range = splitRange,
                    )
                    setProgress { target ->
                        val preferredDirection = when {
                            target > currentRatio -> 1
                            target < currentRatio -> -1
                            else -> 0
                        }
                        dispatchUserSplitRatioChange(snapRatioClearOfBookHinge(target, preferredDirection))
                        true
                    }
                }
                .testTag(handleTestTag),
            contentAlignment = if (posture.isTabletop) Alignment.TopCenter else Alignment.Center,
        ) {
            val orbOffsetModifier = if (posture.isTabletop) {
                val maxOrbTopPx = (heightPx - handleOrbSizePx).roundToInt().coerceAtLeast(0)
                val orbTopPx = (handleCenterYPx - handleOrbSizePx * 0.5f).roundToInt().coerceIn(0, maxOrbTopPx)
                Modifier.absoluteOffset { IntOffset(0, orbTopPx) }
            } else {
                Modifier
            }
            ThemedViewportOverlay(
                modifier = orbOffsetModifier
                    .size(SPLIT_WIPE_HANDLE_ORB_SIZE)
                    .testTag("${handleTestTag}_orb"),
                shape = look.badgeShape,
                containerColor = cs.hudOverlaySurface(look, cs.surfaceContainerLowest),
                contentColor = cs.primary,
                borderColor = cs.primary,
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Compare,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SplitBadgePill(
    text: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedSurface(
        modifier = modifier,
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        shape = look.badgeShape,
        containerColor = cs.hudOverlaySurface(look),
        contentColor = cs.onSurface,
        borderColor = cs.hudOverlayBorderColor(look),
    ) {
        Box(modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing)) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun WorldStats.isGpuOverloadedOrConserve(): Boolean {
    val effectiveBudgetTier = thermalGovernor?.budgetTier ?: budgetTier
    val effectiveGpuOverloaded = thermalGovernor?.gpuOverloaded ?: gpuOverloaded ?: false
    return effectiveGpuOverloaded ||
        effectiveBudgetTier.equals(AdaptiveFrameGovernor.BudgetTier.CONSERVE.name, ignoreCase = true)
}

private fun resolveLiveSplitPostProcessingSupported(
    context: Context,
    renderBackendStatus: RenderBackendStatus,
): Boolean = renderBackendStatus.activeBackend != RenderEngineBackend.FILAMENT ||
    renderBackendStatus.activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
    RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context, allowEglProbe = false)

internal fun RenderBackendStatus.supportsGles3LiveSplitWipe(): Boolean = activeBackend == RenderEngineBackend.OPENGL_ES && detectedGlesMajor >= 3

@Composable
internal fun rememberPhototoolsLiveSplitAvailability(
    host: ViewerHost,
    batterySaverEnabled: Boolean,
    displayTelemetry: DisplayPowerTelemetry,
    renderBackendStatus: RenderBackendStatus,
    stereoPreviewEnabled: Boolean? = null,
    capturingPanorama: Boolean = false,
): LiveSplitWipeAvailability {
    val hostStereoPreviewEnabled by host.stereoPreviewEnabled.collectAsStateWithLifecycle()
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val latestWorldStats by host.latestWorldStats.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val effectiveStereo = stereoPreviewEnabled ?: hostStereoPreviewEnabled
    val effectiveBatterySaver = SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
        batterySaverEnabled = batterySaverEnabled,
        telemetry = displayTelemetry,
    )
    val thermalThrottling = displayTelemetry.powerState.thermalTier != ThermalHeadroomTier.NORMAL
    val gpuOverloadedOrConserve = latestWorldStats.isGpuOverloadedOrConserve()
    val gles3PostProcessSupported = renderBackendStatus.supportsGles3LiveSplitWipe()
    val postProcessingSupported = remember(context, renderBackendStatus) {
        resolveLiveSplitPostProcessingSupported(context, renderBackendStatus)
    }
    return remember(
        effectiveBatterySaver,
        thermalThrottling,
        effectiveStereo,
        renderBackendStatus.activeBackend,
        capturingPanorama,
        gles3PostProcessSupported,
        deviceTier,
        gpuOverloadedOrConserve,
        postProcessingSupported,
    ) {
        CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = effectiveBatterySaver,
            thermalThrottling = thermalThrottling,
            stereoPreviewEnabled = effectiveStereo,
            isFilamentBackend = renderBackendStatus.activeBackend == RenderEngineBackend.FILAMENT,
            capturingPanorama = capturingPanorama,
            isGles3PostProcessSupported = gles3PostProcessSupported,
            deviceTier = deviceTier,
            gpuOverloadedOrConserve = gpuOverloadedOrConserve,
            postProcessingSupported = postProcessingSupported,
        )
    }
}

@Composable
internal fun PhototoolsLookCompareBarHost(
    host: ViewerHost,
    backendCapability: PhototoolsBackendCapability,
    liveSplitAvailability: LiveSplitWipeAvailability,
    currentFilterLabel: String,
    snackbarHostState: SnackbarHostState? = LocalSnackbarHostState.current,
    snackbarScope: CoroutineScope = rememberCoroutineScope(),
) {
    val comparison by host.cinematicLookComparison.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    PhototoolsLookCompareBar(
        comparison = comparison,
        compareEnabled = backendCapability.mode != PhototoolsCapabilityMode.GLES2_DIRECT,
        liveSplitAvailability = liveSplitAvailability,
        onBypassChange = { host.setCinematicLookBypass(it) },
        onSplitWipeToggle = { host.setCinematicLookSplitWipeEnabled(it) },
        onTogglePinReference = {
            if (comparison.referenceLook != null) {
                host.clearPinnedReferenceLook()
            } else {
                host.pinCurrentLookAsReference(label = currentFilterLabel)
            }
        },
        onResetLook = {
            val previous = host.cinematicLook.value
            host.setCinematicLookBypass(false)
            host.auroraWeather.resetCinematicLook()
            if (snackbarHostState != null && previous != CinematicLookSettings.DEFAULT) {
                val msg = ctx.getString(R.string.world_phototools_reset_look_undo)
                val undoLabel = ctx.getString(UiComponentsR.string.shell_undo_action)
                val _ = snackbarScope.launch {
                    val _ = showUndoSnackbar(snackbarHostState, msg, undoLabel) {
                        host.auroraWeather.updateCinematicLook(previous)
                    }
                }
            }
        },
    )
}

internal fun shouldShowViewportLookCompareOverlay(
    liveSplitAvailable: Boolean,
    splitWipeEnabled: Boolean,
    bypassActive: Boolean,
    isolationState: ViewportOverlayIsolationState,
): Boolean = liveSplitAvailable &&
    splitWipeEnabled &&
    !bypassActive &&
    isolationState.allows(ViewportOverlayTier.VIEWPORT_LOOK_COMPARE)

internal fun shouldShowViewportLookCompareOverlay(
    liveSplitAvailable: Boolean,
    splitWipeEnabled: Boolean,
    bypassActive: Boolean,
    capturingPhoto: Boolean,
    capturing360: Boolean,
    showSnapshotPreview: Boolean,
    isInPip: Boolean,
    zenMode: Boolean,
    hud2dEditLayoutMode: Boolean,
    hudEditLayoutMode: Boolean,
    cameraPassthroughActive: Boolean,
    isHidingCaptureOverlaysForSnapshot: Boolean = false,
): Boolean = shouldShowViewportLookCompareOverlay(
    liveSplitAvailable = liveSplitAvailable,
    splitWipeEnabled = splitWipeEnabled,
    bypassActive = bypassActive,
    isolationState = ViewportOverlayIsolationState(
        zenMode = zenMode,
        capturingPhoto = capturingPhoto,
        capturing360 = capturing360,
        isHidingCaptureOverlaysForSnapshot = isHidingCaptureOverlaysForSnapshot,
        showSnapshotPreview = showSnapshotPreview,
        hud2dEditLayoutMode = hud2dEditLayoutMode,
        hudEditLayoutMode = hudEditLayoutMode,
        cameraPassthroughActive = cameraPassthroughActive,
        isInPip = isInPip,
    ),
)

@Composable
internal fun WorldViewportLookCompareHost(state: WorldScreenState) {
    val liveComparison by state.host.cinematicLookComparison.collectAsStateWithLifecycle()
    val liveTelemetry by state.host.displayPowerMonitor.telemetry.collectAsStateWithLifecycle()
    val liveBackendStatus by state.host.renderBackendStatus.collectAsStateWithLifecycle()
    val liveSplitAvailability = rememberPhototoolsLiveSplitAvailability(
        host = state.host,
        batterySaverEnabled = state.batterySaver,
        displayTelemetry = liveTelemetry,
        renderBackendStatus = liveBackendStatus,
        stereoPreviewEnabled = state.stereoEnabled,
        capturingPanorama = state.capturing360,
    )
    ViewportLookCompareOverlay(
        visible = shouldShowViewportLookCompareOverlay(
            liveSplitAvailable = liveSplitAvailability.available,
            splitWipeEnabled = liveComparison.splitWipeEnabled,
            bypassActive = liveComparison.bypassActive,
            isolationState = state.viewportOverlayIsolationState,
        ),
        splitRatio = liveComparison.splitRatio,
        beforeLabel = liveComparison.referenceLabel,
        onSplitRatioChange = { state.host.setCinematicLookSplitRatio(it) },
    )
}

@Composable
internal fun RecycleBitmapOnDispose(bitmap: Bitmap?) {
    DisposableEffect(bitmap) {
        onDispose {
            if (bitmap != null && !bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }
}

@Composable
internal fun rememberFramedSnapshotBeforeBitmap(
    beforeBitmap: Bitmap?,
    enabled: Boolean = true,
    vararg keys: Any?,
    buildFramed: suspend (Bitmap) -> Bitmap?,
): Bitmap? {
    var framedBeforeBitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(beforeBitmap, enabled, *keys) {
        framedBeforeBitmap = if (enabled && beforeBitmap != null && !beforeBitmap.isRecycled) {
            buildFramed(beforeBitmap)
        } else {
            null
        }
    }
    DisposableEffect(framedBeforeBitmap, beforeBitmap) {
        val current = framedBeforeBitmap
        onDispose {
            if (current != null && current !== beforeBitmap && !current.isRecycled) {
                current.recycle()
            }
        }
    }
    return if (enabled) framedBeforeBitmap else null
}

@Composable
internal fun androidx.compose.foundation.layout.BoxScope.SnapshotPreviewBeforeAfterImage(
    displayBmp: Bitmap,
    beforeBmp: Bitmap?,
    beforeLabel: String?,
    retaking: Boolean,
    framingMode: SnapshotFramingMode,
    splitCurtainEnabled: Boolean,
    splitRatio: Float,
    onSplitCurtainEnabledChange: (Boolean) -> Unit,
    onSplitRatioChange: (Float) -> Unit,
) {
    val validBeforeBmp = beforeBmp?.takeUnless { it.isRecycled }
    val imageScale = if (framingMode == SnapshotFramingMode.CROP) {
        ContentScale.Crop
    } else {
        ContentScale.Fit
    }
    if (validBeforeBmp != null && splitCurtainEnabled) {
        SnapshotPreviewSplitCurtain(
            beforeBitmap = validBeforeBmp,
            afterBitmap = displayBmp,
            contentScale = imageScale,
            splitRatio = splitRatio,
            beforeLabel = beforeLabel,
            onSplitRatioChange = onSplitRatioChange,
        )
    } else {
        Image(
            bitmap = displayBmp.asImageBitmap(),
            contentDescription = stringResource(R.string.snapshot_preview_image_cd),
            contentScale = imageScale,
            modifier = Modifier
                .fillMaxSize()
                .testTag("snapshot_preview_image"),
        )
    }
    if (validBeforeBmp != null && !retaking) {
        ThemedHudChip(
            label = stringResource(R.string.snapshot_preview_split_compare_toggle),
            checked = splitCurtainEnabled,
            contentDescription = stringResource(R.string.snapshot_preview_split_compare_cd),
            onClick = { onSplitCurtainEnabledChange(!splitCurtainEnabled) },
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(LocalLinkpointDensity.current.menuItemVerticalPadding)
                .testTag("snapshot_preview_split_compare_toggle"),
        )
    }
}
