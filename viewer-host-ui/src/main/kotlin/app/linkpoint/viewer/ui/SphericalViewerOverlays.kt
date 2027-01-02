package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.themedBorder

/** Localized labels for [SphericalFullscreenViewerModal]. */
data class SphericalViewerLabels(
    val paneTitle: String,
    val backCd: String,
    val gyroLabel: String,
    val gyroOffLabel: String,
    val centerLabel: String,
    val missingImageTitle: String,
    val missingImageSubtitle: String,
)

/** Top compass heading pill (`NW · N 004° · NE` + center tick) matching the approved Stitch design. */
@Composable
fun SphericalCompassHeadingPill(
    yawDeg: Float,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val compass = remember(yawDeg) { SphericalMath.formatCompassHeading(yawDeg) }
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier
                .clip(look.badgeShape)
                .background(cs.hudOverlaySurface(look))
                .themedBorder(shape = look.badgeShape)
                .padding(horizontal = density.controlHorizontalPadding, vertical = density.microSpacing)
                .testTag("spherical_compass_pill"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = density.itemArrangement,
        ) {
            Text(
                text = compass.leftCardinal,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                modifier = Modifier
                    .size(density.microSpacing)
                    .clip(look.hudStatusIndicatorShape)
                    .background(cs.outlineVariant),
            )
            Text(
                text = compass.centerLabel,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                modifier = Modifier
                    .size(density.microSpacing)
                    .clip(look.hudStatusIndicatorShape)
                    .background(cs.outlineVariant),
            )
            Text(
                text = compass.rightCardinal,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(2.dp))
        Box(
            modifier = Modifier
                .width(2.dp)
                .height(density.listSpacing)
                .clip(look.hudStatusIndicatorShape)
                .background(cs.primary),
        )
    }
}

/** Floating circular Gyro toggle and Recenter buttons matching the approved Stitch design. */
@Composable
fun SphericalFloatingQuickControls(
    gyroAvailable: Boolean,
    gyroEnabled: Boolean,
    onToggleGyro: () -> Unit,
    onRecenter: () -> Unit,
    gyroLabel: String,
    gyroOffLabel: String,
    centerLabel: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    Column(
        modifier = modifier,
        verticalArrangement = density.listArrangement,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (gyroAvailable) {
            val gyroBg = if (gyroEnabled) {
                cs.subtleContainerTint(ContainerTone.PRIMARY, highContrast = look.highContrast)
            } else {
                cs.hudOverlaySurface(look)
            }
            val gyroTint = if (gyroEnabled) cs.primary else cs.onSurfaceVariant
            ThemedIconButton(
                onClick = onToggleGyro,
                modifier = Modifier
                    .size(52.dp)
                    .clip(look.badgeShape)
                    .background(gyroBg)
                    .themedBorder(
                        shape = look.badgeShape,
                        color = if (gyroEnabled) cs.primary else cs.outlineVariant,
                    )
                    .testTag("spherical_gyro_toggle"),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = LinkpointIcons.Action.RotateRight,
                        contentDescription = if (gyroEnabled) gyroLabel else gyroOffLabel,
                        tint = gyroTint,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = if (gyroEnabled) gyroLabel else gyroOffLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = gyroTint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        ThemedIconButton(
            onClick = onRecenter,
            modifier = Modifier
                .size(52.dp)
                .clip(look.badgeShape)
                .background(cs.hudOverlaySurface(look))
                .themedBorder(shape = look.badgeShape)
                .testTag("spherical_recenter_button"),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = LinkpointIcons.Action.Straighten,
                    contentDescription = centerLabel,
                    tint = cs.onSurface,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = centerLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Full-screen 360° spherical panorama viewer modal built on [AccessibleModalOverlayHost],
 * shared by `SnapshotPreviewSheet` (full-screen expand) and `OfflineTravelJournalTab`.
 */
@Composable
fun SphericalFullscreenViewerModal(
    title: String,
    subtitle: String?,
    bitmap: Bitmap?,
    initialYawDeg: Float,
    labels: SphericalViewerLabels,
    onDismiss: () -> Unit,
    isMissingImage: Boolean = false,
    topTrailingContent: (@Composable () -> Unit)? = null,
    bottomBarContent: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    var yawDeg by remember(initialYawDeg) { mutableFloatStateOf(SphericalMath.normalizeYawDegrees(initialYawDeg)) }
    var pitchDeg by remember(initialYawDeg) { mutableFloatStateOf(0f) }
    var fovDeg by remember { mutableFloatStateOf(SphericalMath.DEFAULT_FOV_DEG) }
    var gyroAvailable by remember { mutableStateOf(false) }
    var gyroEnabled by remember { mutableStateOf(false) }
    var recenterSignal by remember { mutableIntStateOf(0) }

    AccessibleModalOverlayHost(
        paneTitle = labels.paneTitle,
        onDismiss = onDismiss,
        scrimColor = Color.Transparent,
        overlayTestTag = "spherical_fullscreen_modal",
    ) { _, dismissOverlay ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(cs.surfaceContainerLowest),
        ) {
            if (isMissingImage || bitmap == null || bitmap.isRecycled) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(density.sectionSpacing)
                        .clip(look.cardShape)
                        .background(cs.surfaceContainer)
                        .themedBorder(shape = look.cardShape)
                        .padding(density.screenPadding)
                        .testTag("spherical_missing_placeholder"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = density.listArrangement,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Media.Camera,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(32.dp),
                    )
                    Text(
                        text = labels.missingImageTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = cs.onSurface,
                    )
                    Text(
                        text = labels.missingImageSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            } else {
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
                        yawDeg = SphericalMath.normalizeYawDegrees(initialYawDeg)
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
                        .testTag("spherical_fullscreen_viewport"),
                )
            }

            // Subtle HUD legibility vignette
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 96.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(cs.hudOverlaySurface(look, cs.surfaceContainerLowest), Color.Transparent),
                        ),
                    ),
            )

            // Top translucent app bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(cs.hudOverlaySurface(look))
                    .safeAreaChromePadding(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                    .padding(horizontal = density.controlHorizontalPadding, vertical = density.rowVerticalPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = density.listArrangement,
            ) {
                ThemedIconButton(
                    onClick = dismissOverlay,
                    modifier = Modifier
                        .defaultMinSize(minWidth = density.minTouchTarget, minHeight = density.minTouchTarget)
                        .testTag("spherical_fullscreen_back"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.Back,
                        contentDescription = labels.backCd,
                        tint = cs.onSurface,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (topTrailingContent != null) {
                    topTrailingContent()
                } else {
                    Spacer(Modifier.width(density.minTouchTarget))
                }
            }

            // Top center compass pill
            if (!isMissingImage && bitmap != null && !bitmap.isRecycled) {
                SphericalCompassHeadingPill(
                    yawDeg = yawDeg,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = density.sectionSpacing * 4),
                )

                SphericalFloatingQuickControls(
                    gyroAvailable = gyroAvailable,
                    gyroEnabled = gyroEnabled,
                    onToggleGyro = { gyroEnabled = !gyroEnabled },
                    onRecenter = {
                        yawDeg = SphericalMath.normalizeYawDegrees(initialYawDeg)
                        pitchDeg = 0f
                        fovDeg = SphericalMath.DEFAULT_FOV_DEG
                        recenterSignal += 1
                    },
                    gyroLabel = labels.gyroLabel,
                    gyroOffLabel = labels.gyroOffLabel,
                    centerLabel = labels.centerLabel,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(
                            end = density.screenPadding,
                            bottom = if (bottomBarContent != null) density.sectionSpacing * 8 else density.sectionSpacing * 2,
                        ),
                )
            }

            if (bottomBarContent != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(cs.hudOverlaySurface(look))
                        .padding(horizontal = density.screenPadding, vertical = density.cardPadding),
                ) {
                    bottomBarContent()
                }
            }
        }
    }
}
