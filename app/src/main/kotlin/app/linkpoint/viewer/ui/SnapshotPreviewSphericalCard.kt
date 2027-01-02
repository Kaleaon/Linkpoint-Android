package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.viewportBoundedAspectRatio

/**
 * Coordinates inline 360° spherical preview, raw 2D equirectangular toggle, and full-screen
 * modal expansion for [SnapshotPreviewSheet].
 */
@Composable
internal fun SnapshotPreview360Host(
    is360Panorama: Boolean,
    retaking: Boolean,
    activeBitmap: Bitmap?,
    snapshotName: String,
    localW: Int,
    localH: Int,
    formatLabel: String,
    raw2dContent: @Composable () -> Unit,
) {
    val density = LocalLinkpointDensity.current
    var inspectRaw2dFrame by remember(activeBitmap, is360Panorama) { mutableStateOf(false) }
    var expandFullscreen360 by remember(activeBitmap, is360Panorama) { mutableStateOf(false) }

    if (is360Panorama && !inspectRaw2dFrame && !retaking && activeBitmap != null && !activeBitmap.isRecycled) {
        SnapshotPreviewSphericalCard(
            bitmap = activeBitmap,
            initialHeadingDeg = 0f,
            localW = localW,
            localH = localH,
            formatLabel = formatLabel,
            onInspectRaw2d = { inspectRaw2dFrame = true },
            onExpandFullscreen = { expandFullscreen360 = true },
        )
    } else {
        raw2dContent()
        if (is360Panorama && !retaking && activeBitmap != null && !activeBitmap.isRecycled) {
            ThemedButton(
                onClick = { inspectRaw2dFrame = false },
                variant = ThemedButtonVariant.TONAL,
                contentPadding = density.buttonContentPadding,
                modifier = Modifier.testTag("snapshot_preview_return_to_360"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Media.Panorama360,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(density.compactSpacing))
                Text(stringResource(R.string.snapshot_preview_360_view))
            }
        }
    }

    if (expandFullscreen360 && activeBitmap != null && !activeBitmap.isRecycled) {
        SphericalFullscreenViewerModal(
            title = snapshotName.ifBlank { stringResource(R.string.snapshot_preview_360_fullscreen_title) },
            subtitle = "${localW}x$localH · $formatLabel",
            bitmap = activeBitmap,
            initialYawDeg = 0f,
            labels = SphericalViewerLabels(
                paneTitle = stringResource(R.string.snapshot_preview_360_fullscreen_title),
                backCd = stringResource(R.string.snapshot_preview_360_back_cd),
                gyroLabel = stringResource(R.string.snapshot_preview_gyro_label),
                gyroOffLabel = stringResource(R.string.snapshot_preview_gyro_off),
                centerLabel = stringResource(R.string.snapshot_preview_recenter_label),
                missingImageTitle = stringResource(R.string.snapshot_preview_360_missing_title),
                missingImageSubtitle = stringResource(R.string.snapshot_preview_360_missing_subtitle),
            ),
            onDismiss = { expandFullscreen360 = false },
        )
    }
}

/**
 * Interactive inline 360° spherical preview card for [SnapshotPreviewSheet], with one-tap
 * controls to toggle gyroscope look-around, recenter, inspect the raw 2D equirectangular frame,
 * or expand into [SphericalFullscreenViewerModal].
 */
@Composable
internal fun SnapshotPreviewSphericalCard(
    bitmap: Bitmap,
    initialHeadingDeg: Float,
    localW: Int,
    localH: Int,
    formatLabel: String,
    onInspectRaw2d: () -> Unit,
    onExpandFullscreen: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    var yawDeg by remember(bitmap, initialHeadingDeg) {
        mutableFloatStateOf(SphericalMath.normalizeYawDegrees(initialHeadingDeg))
    }
    var pitchDeg by remember(bitmap) { mutableFloatStateOf(0f) }
    var fovDeg by remember(bitmap) { mutableFloatStateOf(SphericalMath.DEFAULT_FOV_DEG) }
    var gyroAvailable by remember { mutableStateOf(false) }
    var gyroEnabled by remember { mutableStateOf(false) }
    var recenterSignal by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("snapshot_preview_spherical_card"),
        verticalArrangement = density.itemArrangement,
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .viewportBoundedAspectRatio(
                    ratio = 16f / 9f,
                    compactHeightFraction = 0.42f,
                    minHeight = 140.dp,
                )
                .clip(look.cardShape)
                .background(cs.surfaceContainerLowest)
                .themedBorder(shape = look.cardShape),
        ) {
            SphericalPanoramaViewport(
                bitmap = bitmap,
                yawDeg = yawDeg,
                pitchDeg = pitchDeg,
                fovDeg = fovDeg,
                onCameraChange = { y, p, f ->
                    yawDeg = y
                    pitchDeg = p
                    fovDeg = f
                },
                onRecenter = {
                    yawDeg = SphericalMath.normalizeYawDegrees(initialHeadingDeg)
                    pitchDeg = 0f
                    fovDeg = SphericalMath.DEFAULT_FOV_DEG
                    recenterSignal += 1
                },
                gyroEnabled = gyroEnabled,
                onGyroAvailabilityChange = { available ->
                    gyroAvailable = available
                    if (!available) gyroEnabled = false
                },
                gyroRecenterSignal = recenterSignal,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("snapshot_preview_spherical_viewport"),
            )

            // Top-left 360° badge
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(density.menuItemVerticalPadding)
                    .clip(look.badgeShape)
                    .background(cs.primaryContainer)
                    .padding(horizontal = density.hudChipHorizontalPadding, vertical = density.microSpacing),
            ) {
                Text(
                    text = stringResource(R.string.snapshot_preview_360_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onPrimaryContainer,
                )
            }

            // Top-right Expand full screen button
            ThemedIconButton(
                onClick = onExpandFullscreen,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(density.microSpacing)
                    .defaultMinSize(minWidth = density.minTouchTarget, minHeight = density.minTouchTarget)
                    .clip(look.badgeShape)
                    .background(cs.hudOverlaySurface(look))
                    .testTag("snapshot_preview_360_expand"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Layout.OpenInFull,
                    contentDescription = stringResource(R.string.snapshot_preview_expand_fullscreen_cd),
                    tint = cs.onSurface,
                    modifier = Modifier.size(20.dp),
                )
            }

            // Bottom-right quick actions: Gyro, Center, 2D Frame
            ThemedFlowActionRow(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(density.listSpacing),
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing, Alignment.End),
            ) {
                if (gyroAvailable) {
                    ThemedButton(
                        onClick = { gyroEnabled = !gyroEnabled },
                        variant = if (gyroEnabled) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.TONAL,
                        contentPadding = density.textButtonContentPadding,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 36.dp)
                            .testTag("snapshot_preview_360_gyro_toggle"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.RotateRight,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(density.hudChipIconGap))
                        Text(
                            text = if (gyroEnabled) {
                                stringResource(R.string.snapshot_preview_gyro_label)
                            } else {
                                stringResource(R.string.snapshot_preview_gyro_off)
                            },
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                ThemedButton(
                    onClick = {
                        yawDeg = SphericalMath.normalizeYawDegrees(initialHeadingDeg)
                        pitchDeg = 0f
                        fovDeg = SphericalMath.DEFAULT_FOV_DEG
                        recenterSignal += 1
                    },
                    variant = ThemedButtonVariant.TONAL,
                    contentPadding = density.textButtonContentPadding,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 36.dp)
                        .testTag("snapshot_preview_360_recenter"),
                ) {
                    Text(
                        text = stringResource(R.string.snapshot_preview_recenter_label),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                ThemedButton(
                    onClick = onInspectRaw2d,
                    variant = ThemedButtonVariant.TONAL,
                    contentPadding = density.textButtonContentPadding,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 36.dp)
                        .testTag("snapshot_preview_360_raw_2d"),
                ) {
                    Text(
                        text = stringResource(R.string.snapshot_preview_raw_2d),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }

        Text(
            text = "${localW}x$localH · $formatLabel",
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}
