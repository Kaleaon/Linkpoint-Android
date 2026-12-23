package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import kotlin.math.roundToInt

internal const val HUD_LOUPE_ZOOM_FACTOR = 4f
private val HUD_LOUPE_DIAMETER_DP = 144.dp
private val HUD_LOUPE_OFFSET_ABOVE_FINGER_DP = 96.dp
private val HUD_LOUPE_EDGE_MARGIN_DP = 12.dp

/**
 * Pure-Kotlin geometry solver for placing the 4x circular HUD loupe above the fingertip while
 * keeping both the loupe and its attached action pill cleanly inside the viewport bounds.
 */
internal fun computeHudLoupeCenterPx(
    fingerX: Float,
    fingerY: Float,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    loupeRadiusPx: Float,
    offsetAboveFingerPx: Float,
    edgeMarginPx: Float,
    pillClearancePx: Float,
): Pair<Float, Float> {
    val safeW = viewportWidthPx.coerceAtLeast(1f)
    val safeH = viewportHeightPx.coerceAtLeast(1f)
    val minX = (loupeRadiusPx + edgeMarginPx).coerceAtMost(safeW * 0.5f)
    val maxX = (safeW - loupeRadiusPx - edgeMarginPx).coerceAtLeast(minX)
    val minY = (loupeRadiusPx + edgeMarginPx).coerceAtMost(safeH * 0.5f)
    val maxY = (safeH - loupeRadiusPx - pillClearancePx - edgeMarginPx).coerceAtLeast(minY)
    val desiredY = fingerY - offsetAboveFingerPx
    val centerY = if (desiredY >= minY) {
        desiredY.coerceIn(minY, maxY)
    } else {
        (fingerY + offsetAboveFingerPx).coerceIn(minY, maxY)
    }
    val centerX = fingerX.coerceIn(minX, maxX)
    return centerX to centerY
}

/**
 * Floating 4x circular HUD precision magnifier overlay over a frozen `WorldSurfaceView` bitmap.
 *
 * Renders:
 * - A 4x magnified circular viewport lens offset above the fingertip with a `4x` badge and fine
 *   center crosshair reticle.
 * - A subtle touch-point ring at the active finger coordinate.
 * - A slim translucent pill directly below the loupe showing "Release to Tap" and a "Pin Macro"
 *   toggle button.
 */
@Composable
internal fun HudPrecisionLoupeOverlay(
    snapshotBitmap: Bitmap?,
    reticleX: Float,
    reticleY: Float,
    pinOnRelease: Boolean,
    onTogglePinOnRelease: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalDensity.current
    val imageBitmap = remember(snapshotBitmap) {
        snapshotBitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }
    val loupeDesc = stringResource(R.string.world_hud_loupe_overlay_cd)
    val badgeLabel = stringResource(R.string.world_hud_loupe_zoom_badge)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .semantics { contentDescription = loupeDesc }
            .testTag("world_hud_loupe_overlay"),
    ) {
        val viewportWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val viewportHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val loupeDiameterPx = with(density) { HUD_LOUPE_DIAMETER_DP.toPx() }
        val loupeRadiusPx = loupeDiameterPx * 0.5f
        val offsetAbovePx = with(density) { HUD_LOUPE_OFFSET_ABOVE_FINGER_DP.toPx() }
        val edgeMarginPx = with(density) { HUD_LOUPE_EDGE_MARGIN_DP.toPx() }
        val pillClearancePx = with(density) { 56.dp.toPx() }

        val (centerX, centerY) = computeHudLoupeCenterPx(
            fingerX = reticleX,
            fingerY = reticleY,
            viewportWidthPx = viewportWidthPx,
            viewportHeightPx = viewportHeightPx,
            loupeRadiusPx = loupeRadiusPx,
            offsetAboveFingerPx = offsetAbovePx,
            edgeMarginPx = edgeMarginPx,
            pillClearancePx = pillClearancePx,
        )

        // Subtle touch-point ring at the finger coordinate on the viewport.
        Canvas(modifier = Modifier.fillMaxSize()) {
            val fingerRingRadius = 14.dp.toPx()
            drawCircle(
                color = cs.primary.copy(alpha = 0.16f),
                radius = fingerRingRadius,
                center = Offset(reticleX, reticleY),
            )
            drawCircle(
                color = cs.primary.copy(alpha = 0.78f),
                radius = fingerRingRadius,
                center = Offset(reticleX, reticleY),
                style = Stroke(width = 2.dp.toPx()),
            )
        }

        // Circular 4x Loupe + attached translucent pill below it.
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .offset {
                    val left = (centerX - loupeRadiusPx).roundToInt()
                    val top = (centerY - loupeRadiusPx).roundToInt()
                    IntOffset(left, top)
                }
                .testTag("world_hud_loupe_lens_group"),
        ) {
            Box(
                contentAlignment = Alignment.TopCenter,
                modifier = Modifier
                    .size(HUD_LOUPE_DIAMETER_DP)
                    .testTag("world_hud_loupe_circle"),
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val radius = size.minDimension * 0.5f
                    val center = Offset(size.width * 0.5f, size.height * 0.5f)
                    val clipOval = Path().apply {
                        addOval(Rect(center = center, radius = radius))
                    }
                    drawCircle(
                        color = cs.surfaceContainerLowest.copy(alpha = 0.92f),
                        radius = radius,
                        center = center,
                    )
                    if (imageBitmap != null) {
                        val bmpW = imageBitmap.width.coerceAtLeast(1)
                        val bmpH = imageBitmap.height.coerceAtLeast(1)
                        val normX = (reticleX / viewportWidthPx).coerceIn(0f, 1f)
                        val normY = (reticleY / viewportHeightPx).coerceIn(0f, 1f)
                        val srcWidth = (bmpW / HUD_LOUPE_ZOOM_FACTOR * (size.width / viewportWidthPx))
                            .roundToInt()
                            .coerceIn(1, bmpW)
                        val srcHeight = (bmpH / HUD_LOUPE_ZOOM_FACTOR * (size.height / viewportHeightPx))
                            .roundToInt()
                            .coerceIn(1, bmpH)
                        val srcLeft = (normX * bmpW - srcWidth * 0.5f)
                            .roundToInt()
                            .coerceIn(0, (bmpW - srcWidth).coerceAtLeast(0))
                        val srcTop = (normY * bmpH - srcHeight * 0.5f)
                            .roundToInt()
                            .coerceIn(0, (bmpH - srcHeight).coerceAtLeast(0))
                        clipPath(clipOval) {
                            drawImage(
                                image = imageBitmap,
                                srcOffset = IntOffset(srcLeft, srcTop),
                                srcSize = IntSize(srcWidth, srcHeight),
                                dstOffset = IntOffset.Zero,
                                dstSize = IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1)),
                            )
                        }
                    }

                    // Fine center crosshair reticle.
                    val strokePx = 1.dp.toPx()
                    val crosshairColor = cs.primary.copy(alpha = 0.78f)
                    drawLine(
                        color = crosshairColor,
                        start = Offset(0f, center.y),
                        end = Offset(size.width, center.y),
                        strokeWidth = strokePx,
                    )
                    drawLine(
                        color = crosshairColor,
                        start = Offset(center.x, 0f),
                        end = Offset(center.x, size.height),
                        strokeWidth = strokePx,
                    )
                    drawCircle(
                        color = cs.primary.copy(alpha = 0.22f),
                        radius = 6.dp.toPx(),
                        center = center,
                    )
                    drawCircle(
                        color = cs.primary,
                        radius = 6.dp.toPx(),
                        center = center,
                        style = Stroke(width = 1.5.dp.toPx()),
                    )

                    // Outer primary ring.
                    drawCircle(
                        color = cs.primary.copy(alpha = 0.85f),
                        radius = radius - 1.dp.toPx(),
                        center = center,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }

                // 4x magnification badge anchored near top of lens.
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    containerColor = cs.surfaceContainer.copy(alpha = 0.9f),
                    shape = look.badgeShape,
                    borderColor = cs.outlineVariant.copy(alpha = 0.55f),
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .testTag("world_hud_loupe_zoom_badge"),
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            // Slim translucent pill attached directly below the circular loupe.
            val densityTokens = look.densityTokens
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                containerColor = cs.surfaceContainer.copy(alpha = 0.92f),
                shape = look.chipShape,
                borderColor = cs.outlineVariant.copy(alpha = 0.65f),
                modifier = Modifier
                    .padding(top = 4.dp)
                    .testTag("world_hud_loupe_action_pill"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.world_hud_loupe_release_to_tap),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ThemedChip(
                        onClick = onTogglePinOnRelease,
                        selected = pinOnRelease,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.PushPin,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                        },
                        label = {
                            Text(
                                text = stringResource(R.string.world_hud_loupe_pin_macro),
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier.testTag("world_hud_loupe_pin_macro_btn"),
                    )
                }
            }
        }
    }
}

/** Dialog for naming a newly recorded [app.linkpoint.viewer.world.HudTapMacro] or renaming an existing one. */
@Composable
internal fun HudTapMacroNameDialog(
    title: String,
    initialLabel: String,
    hudLabel: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draftName by remember(initialLabel) { mutableStateOf(initialLabel) }
    val canConfirm = draftName.trim().isNotEmpty()
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(R.string.world_hud_macro_dialog_target_hud, hudLabel),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ThemedTextField(
                    value = draftName,
                    onValueChange = { draftName = it.take(64) },
                    label = { Text(stringResource(R.string.world_hud_macro_name_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("world_hud_macro_name_input"),
                )
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = { onConfirm(draftName.trim()) },
                enabled = canConfirm,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_hud_macro_name_confirm"),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_hud_macro_name_cancel"),
            ) {
                Text(stringResource(R.string.settings_cache_settings_cancel))
            }
        },
    )
}
