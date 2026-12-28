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
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookComparisonState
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
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.LinkpointUiAudio
import app.linkpoint.viewer.ui.components.SliderHapticTracker
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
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
import kotlin.math.abs
import kotlin.math.roundToInt

private const val SPLIT_KEYBOARD_STEP = 0.05f
private const val SPLIT_WIPE_HINGE_RATIO_EPSILON = 1e-4f
internal val SPLIT_WIPE_HANDLE_EXCLUSION_MAX_HALF_HEIGHT = 48.dp
private val SPLIT_WIPE_HANDLE_ORB_SIZE = 32.dp
private val SPLIT_WIPE_HANDLE_VERTICAL_PADDING = 8.dp

/** Hinge span along the active posture axis in overlay-local pixels. */
internal data class SplitWipeLocalHingeSpanPx(
    val startPx: Float,
    val endPx: Float,
) {
    val sizePx: Float get() = (endPx - startPx).coerceAtLeast(0f)
    val centerPx: Float get() = (startPx + endPx) * 0.5f
}

/**
 * Converts [WindowPostureState.hingeBoundsPx] and [resolveMinHingeGapDp] into overlay-local
 * coordinates along the separating axis (vertical Y for `TABLETOP`, horizontal X for `BOOK`).
 *
 * Returns `null` for `FLAT` posture, missing/non-finite bounds, or when the hinge does not divide
 * the overlay container (for example when a side cockpit pane already confines the viewport to one
 * half of the display).
 */
internal fun resolveLocalHingeSpanPx(
    posture: WindowPostureState,
    containerOriginXPx: Float,
    containerOriginYPx: Float,
    containerWidthPx: Float,
    containerHeightPx: Float,
    density: Float,
): SplitWipeLocalHingeSpanPx? {
    val bounds = posture.hingeBoundsPx ?: return null
    val safeDensity = if (density.isFinite()) density.coerceAtLeast(0f) else 0f
    val minHingeGapPx = resolveMinHingeGapDp(posture) * safeDensity
    val geometry = when {
        posture.isTabletop -> {
            if (!containerOriginYPx.isFinite() || !containerHeightPx.isFinite() || containerHeightPx <= 0f) {
                return null
            }
            computeHingeSplitGeometry(
                containerOriginPx = containerOriginYPx,
                containerSizePx = containerHeightPx,
                hingeStartPx = bounds.top.toFloat(),
                hingeEndPx = bounds.bottom.toFloat(),
                minHingeGapPx = minHingeGapPx,
            )
        }

        posture.isBook -> {
            if (!containerOriginXPx.isFinite() || !containerWidthPx.isFinite() || containerWidthPx <= 0f) {
                return null
            }
            computeHingeSplitGeometry(
                containerOriginPx = containerOriginXPx,
                containerSizePx = containerWidthPx,
                hingeStartPx = bounds.left.toFloat(),
                hingeEndPx = bounds.right.toFloat(),
                minHingeGapPx = minHingeGapPx,
            )
        }

        else -> null
    } ?: return null
    return SplitWipeLocalHingeSpanPx(
        startPx = geometry.leadingSizePx,
        endPx = geometry.leadingSizePx + geometry.hingeGapPx,
    )
}

/**
 * Resolves the vertical center of the `32.dp` split-wipe grab orb in overlay-local pixels.
 *
 * In `TABLETOP` posture, centers the orb in the upper pane above the horizontal hinge. If the
 * upper pane is shorter than the orb plus vertical padding, places the orb in the larger vertical
 * pane instead of clipping it. In `FLAT`/`BOOK` postures or when the hinge falls outside the
 * overlay container, centers the orb vertically in the container.
 */
internal fun resolveSplitWipeHandleCenterYPx(
    containerHeightPx: Float,
    handleSizePx: Float,
    posture: WindowPostureState,
    containerOriginYPx: Float = 0f,
    density: Float = 1f,
    verticalPaddingPx: Float = 0f,
): Float {
    if (!containerHeightPx.isFinite() || containerHeightPx <= 0f) return 0f
    val defaultCenterY = containerHeightPx * 0.5f
    if (!posture.isTabletop) return defaultCenterY

    val hingeSpan = resolveLocalHingeSpanPx(
        posture = posture,
        containerOriginXPx = 0f,
        containerOriginYPx = containerOriginYPx,
        containerWidthPx = 1f,
        containerHeightPx = containerHeightPx,
        density = density,
    ) ?: return defaultCenterY

    val safeHandleSize = if (handleSizePx.isFinite()) handleSizePx.coerceAtLeast(0f) else 0f
    val safePadding = if (verticalPaddingPx.isFinite()) verticalPaddingPx.coerceAtLeast(0f) else 0f
    val minPaneForOrb = safeHandleSize + safePadding * 2f

    val upperHeight = hingeSpan.startPx.coerceAtLeast(0f)
    val lowerTop = hingeSpan.endPx.coerceIn(0f, containerHeightPx)
    val lowerHeight = (containerHeightPx - lowerTop).coerceAtLeast(0f)

    val rawCenterY = when {
        upperHeight >= minPaneForOrb -> upperHeight * 0.5f
        lowerHeight > upperHeight -> lowerTop + lowerHeight * 0.5f
        else -> upperHeight * 0.5f
    }

    val halfOrb = safeHandleSize * 0.5f
    val minCenterY = minOf(halfOrb, defaultCenterY)
    val maxCenterY = maxOf(containerHeightPx - halfOrb, defaultCenterY)
    return rawCenterY.coerceIn(minCenterY, maxCenterY)
}

/**
 * Nudges a [splitRatio] whose `48.dp` drag strip overlaps a separating vertical `BOOK` hinge to
 * the nearest safe side within [CinematicLook.MIN_SPLIT_WIPE_RATIO]..[CinematicLook.MAX_SPLIT_WIPE_RATIO].
 *
 * When [preferredDirection] is negative (`-1`) or positive (`+1`), prefers jumping to the left or
 * right safe side respectively so keyboard arrow steps skip cleanly across the hinge band. Returns
 * the clamped [splitRatio] unchanged outside `BOOK` posture or when the hinge falls outside the
 * overlay container.
 */
internal fun resolveHingeSafeSplitRatio(
    splitRatio: Float,
    containerWidthPx: Float,
    handleStripWidthPx: Float,
    posture: WindowPostureState,
    containerOriginXPx: Float = 0f,
    density: Float = 1f,
    preferredDirection: Int = 0,
): Float {
    val clamped = CinematicLook.clampSplitRatio(splitRatio)
    if (!posture.isBook || !containerWidthPx.isFinite() || containerWidthPx <= 0f) {
        return clamped
    }
    val hingeSpan = resolveLocalHingeSpanPx(
        posture = posture,
        containerOriginXPx = containerOriginXPx,
        containerOriginYPx = 0f,
        containerWidthPx = containerWidthPx,
        containerHeightPx = 1f,
        density = density,
    ) ?: return clamped

    val halfStripPx = if (handleStripWidthPx.isFinite()) {
        handleStripWidthPx.coerceAtLeast(0f) * 0.5f
    } else {
        0f
    }
    val leftSafeX = hingeSpan.startPx - halfStripPx
    val rightSafeX = hingeSpan.endPx + halfStripPx
    val currentX = containerWidthPx * clamped
    if (currentX <= leftSafeX + 0.01f || currentX >= rightSafeX - 0.01f) {
        return clamped
    }

    val leftSafeRatio = (leftSafeX / containerWidthPx).takeIf {
        it >= CinematicLook.MIN_SPLIT_WIPE_RATIO && it <= CinematicLook.MAX_SPLIT_WIPE_RATIO
    }
    val rightSafeRatio = (rightSafeX / containerWidthPx).takeIf {
        it >= CinematicLook.MIN_SPLIT_WIPE_RATIO && it <= CinematicLook.MAX_SPLIT_WIPE_RATIO
    }

    return when {
        preferredDirection < 0 -> leftSafeRatio ?: rightSafeRatio ?: clamped

        preferredDirection > 0 -> rightSafeRatio ?: leftSafeRatio ?: clamped

        leftSafeRatio != null && rightSafeRatio != null -> {
            if (abs(currentX - leftSafeX) <= abs(rightSafeX - currentX)) {
                leftSafeRatio
            } else {
                rightSafeRatio
            }
        }

        else -> leftSafeRatio ?: rightSafeRatio ?: clamped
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
    val centerY = if (centerYPx.isFinite()) {
        centerYPx.coerceIn(0f, height)
    } else {
        height * 0.5f
    }
    val top = (centerY - maxVerticalHalfSpanPx).coerceIn(0f, height)
    val bottom = (centerY + maxVerticalHalfSpanPx).coerceIn(0f, height)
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
            ThemedHudChip(
                label = stringResource(R.string.phototools_split_compare),
                icon = Icons.Filled.Compare,
                checked = splitActive,
                enabled = liveSplitAvailability.available,
                contentDescription = stringResource(R.string.phototools_split_compare_cd),
                onClick = { onSplitWipeToggle(!comparison.splitWipeEnabled) },
                modifier = Modifier.testTag("phototools_split_compare"),
            )
            val hasPinnedReference = comparison.referenceLook != null
            ThemedHudChip(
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
            ThemedHudChip(
                label = stringResource(R.string.world_phototools_reset_look),
                icon = LinkpointIcons.Action.Restart,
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
    val shape = look.chipShape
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

    ThemedSurface(
        modifier = modifier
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
            },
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
                tint = fgColor,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = fgColor,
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
    SplitWipeDividerChrome(
        splitRatio = splitRatio,
        beforeLabel = beforeLabel ?: stringResource(R.string.phototools_compare_before_badge),
        afterLabel = stringResource(R.string.phototools_compare_after_badge),
        onSplitRatioChange = onSplitRatioChange,
        overlayTestTag = "viewport_look_compare_overlay",
        handleTestTag = "viewport_look_compare_handle",
        beforeBadgeTestTag = "viewport_look_compare_before_badge",
        afterBadgeTestTag = "viewport_look_compare_after_badge",
        modifier = modifier.fillMaxSize(),
        badgeInsetModifier = Modifier
            .worldHudOverlayInsetPadding(LocalShellOverlayInsets.current)
            .then(badgeInsetModifier),
    )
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
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalDensity.current
    val posture = LocalWindowPosture.current
    val clampedRatio = CinematicLook.clampSplitRatio(splitRatio)
    val splitRange = CinematicLook.MIN_SPLIT_WIPE_RATIO..CinematicLook.MAX_SPLIT_WIPE_RATIO
    val currentRatio by rememberUpdatedState(clampedRatio)
    val currentOnSplitRatioChange by rememberUpdatedState(onSplitRatioChange)
    val currentPosture by rememberUpdatedState(posture)
    var overlayOriginInWindow by remember { mutableStateOf<IntOffset?>(null) }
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
                if (nextOrigin != overlayOriginInWindow) {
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
        val originXPx = overlayOriginInWindow?.x?.toFloat()
        val originYPx = overlayOriginInWindow?.y?.toFloat() ?: 0f
        val handleCenterYPx = resolveSplitWipeHandleCenterYPx(
            containerHeightPx = heightPx,
            handleSizePx = handleOrbSizePx,
            posture = posture,
            containerOriginYPx = originYPx,
            density = density.density,
            verticalPaddingPx = handleVerticalPaddingPx,
        )

        LaunchedEffect(posture, widthPx, originXPx) {
            if (!posture.isBook || originXPx == null) return@LaunchedEffect
            val safeRatio = resolveHingeSafeSplitRatio(
                splitRatio = currentRatio,
                containerWidthPx = widthPx,
                handleStripWidthPx = handleStripWidthPx.toFloat(),
                posture = posture,
                containerOriginXPx = originXPx,
                density = density.density,
            )
            if (abs(safeRatio - currentRatio) > SPLIT_WIPE_HINGE_RATIO_EPSILON) {
                currentOnSplitRatioChange(safeRatio)
            }
        }

        // Non-touch-intercepting Before / After badges pinned near the physical top-left / top-right corners
        // to match the physical left-to-right clipRect and Filament sub-viewport geometry in RTL locales.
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
                    .padding(8.dp)
                    .testTag(beforeBadgeTestTag),
            )
            SplitBadgePill(
                text = afterLabel,
                modifier = Modifier
                    .align(AbsoluteAlignment.TopRight)
                    .padding(8.dp)
                    .testTag(afterBadgeTestTag),
            )
        }

        // Vertical divider line with subtle scrim halo for legibility over bright skies.
        Box(
            modifier = Modifier
                .align(AbsoluteAlignment.TopLeft)
                .fillMaxHeight()
                .width(4.dp)
                .absoluteOffset { IntOffset(splitXPx - scrimHalfWidthPx, 0) }
                .background(cs.scrim.copy(alpha = 0.45f)),
        )
        Box(
            modifier = Modifier
                .align(AbsoluteAlignment.TopLeft)
                .fillMaxHeight()
                .width(2.dp)
                .absoluteOffset { IntOffset(splitXPx - lineHalfWidthPx, 0) }
                .background(cs.inverseOnSurface.copy(alpha = if (look.hudOverlaySurfaceAlpha >= 1f) 1f else 0.92f)),
        )

        fun resolveBookHingeSafeRatio(
            targetRatio: Float,
            preferredDirection: Int = 0,
        ): Float = resolveHingeSafeSplitRatio(
            splitRatio = targetRatio,
            containerWidthPx = widthPx,
            handleStripWidthPx = handleStripWidthPx.toFloat(),
            posture = currentPosture,
            containerOriginXPx = currentOverlayOriginInWindow?.x?.toFloat() ?: 0f,
            density = density.density,
            preferredDirection = preferredDirection,
        )

        // Dedicated 48dp touch strip centered on the split line so drags move the seam
        // without blocking camera orbit or pinch-to-zoom outside the strip.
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
                                dispatchUserSplitRatioChange(
                                    resolveBookHingeSafeRatio(
                                        targetRatio = currentRatio - SPLIT_KEYBOARD_STEP,
                                        preferredDirection = -1,
                                    ),
                                )
                                true
                            }

                            Key.DirectionRight -> {
                                dispatchUserSplitRatioChange(
                                    resolveBookHingeSafeRatio(
                                        targetRatio = currentRatio + SPLIT_KEYBOARD_STEP,
                                        preferredDirection = 1,
                                    ),
                                )
                                true
                            }

                            else -> false
                        }
                    },
                )
                .pointerInput(widthPx) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val safeRatio = resolveBookHingeSafeRatio(currentRatio)
                            if (abs(safeRatio - currentRatio) > SPLIT_WIPE_HINGE_RATIO_EPSILON) {
                                dispatchUserSplitRatioChange(safeRatio)
                            }
                        },
                        onDragCancel = {
                            val safeRatio = resolveBookHingeSafeRatio(currentRatio)
                            if (abs(safeRatio - currentRatio) > SPLIT_WIPE_HINGE_RATIO_EPSILON) {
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
                        dispatchUserSplitRatioChange(resolveBookHingeSafeRatio(target))
                        true
                    }
                }
                .testTag(handleTestTag),
            contentAlignment = Alignment.TopCenter,
        ) {
            ThemedSurface(
                modifier = Modifier
                    .absoluteOffset {
                        IntOffset(0, (handleCenterYPx - handleOrbSizePx * 0.5f).roundToInt())
                    }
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
                        imageVector = Icons.Filled.Compare,
                        contentDescription = null,
                        tint = cs.primary,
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
        Box(modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp)) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurface,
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
) {
    val comparison by host.cinematicLookComparison.collectAsStateWithLifecycle()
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
            host.setCinematicLookBypass(false)
            host.auroraWeather.resetCinematicLook()
        },
    )
}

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
        visible = liveSplitAvailability.available &&
            liveComparison.splitWipeEnabled &&
            !liveComparison.bypassActive &&
            !state.capturingPhoto &&
            !state.capturing360 &&
            !state.showSnapshotPreview &&
            !state.isInPip,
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
