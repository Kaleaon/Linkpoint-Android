package app.linkpoint.viewer.ui.crystal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportPresentationMode
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus

data class TeleportMilestone(
    val key: String,
    val label: String,
    val minPercent: Int,
    val icon: ImageVector
)

val TELEPORT_MILESTONES = listOf(
    TeleportMilestone("initiating", "Resolve", 15, Icons.Filled.Place),
    TeleportMilestone("contacting", "Contact", 40, Icons.Filled.Radio),
    TeleportMilestone("preparing", "Prepare", 65, Icons.Filled.Description),
    TeleportMilestone("arriving", "Arrive", 90, Icons.Filled.Explore)
)

/**
 * Lightweight, non-blocking top status banner for cross-region teleport transitions
 * (Aurora-Viewer fast-teleport model).
 *
 * - Same-region jumps (`TeleportPresentationMode.SILENT_LOCAL`) render nothing at all so the
 *   3D viewport stays uninterrupted with zero loading screen.
 * - Cross-region transfers (`TeleportPresentationMode.BANNER_REMOTE`) float cleanly at the top
 *   of the screen without dimming or blocking interaction, expanding inline with recovery actions
 *   (Retry, Home, Dismiss) only if a teleport fails.
 */
@Composable
fun TeleportModalSheet(
    session: ViewerSession,
    modifier: Modifier = Modifier
) {
    val teleportState by session.teleportSession.collectAsState()
    val teleport = teleportState ?: return
    if (teleport.presentationMode == TeleportPresentationMode.SILENT_LOCAL &&
        teleport.phase != TeleportPhase.FAILED
    ) {
        return
    }

    TeleportModalSheetContent(
        teleport = teleport,
        onRetry = { session.retryTeleport() },
        onRetryHome = { session.teleportHome() },
        onCancel = { session.cancelTeleportSession() },
        modifier = modifier
    )
}

@Composable
fun TeleportModalSheetContent(
    teleport: TeleportSessionState,
    onRetry: () -> Unit,
    onRetryHome: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isFailed = teleport.phase == TeleportPhase.FAILED
    val percent = teleport.stepPercent.coerceIn(0, 100)
    val cs = MaterialTheme.colorScheme
    val errColor = cs.error

    Box(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .testTag("teleport_status_banner"),
            shape = MaterialTheme.shapes.medium,
            color = if (isFailed) cs.errorContainer.copy(alpha = 0.96f) else cs.surfaceContainerHigh.copy(alpha = 0.94f),
            contentColor = if (isFailed) cs.onErrorContainer else cs.onSurface,
            tonalElevation = 6.dp,
            shadowElevation = 6.dp,
            border = BorderStroke(
                width = 1.dp,
                color = if (isFailed) errColor else cs.primary.copy(alpha = 0.55f),
            ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (isFailed) Icons.Filled.Warning else Icons.Filled.Explore,
                        contentDescription = null,
                        tint = if (isFailed) errColor else cs.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isFailed) {
                                "Teleport failed · ${teleport.regionName ?: teleport.destination.ifBlank { "Destination" }}"
                            } else {
                                "Teleporting to ${teleport.regionName ?: teleport.destination.ifBlank { "Destination" }}"
                            },
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                        )
                        Text(
                            text = teleport.statusText.ifBlank {
                                if (isFailed) "Unable to complete transfer" else "Connecting to destination region..."
                            },
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = if (isFailed) cs.onErrorContainer else cs.onSurfaceVariant,
                            ),
                            maxLines = 2,
                            modifier = if (isFailed) {
                                Modifier.linkpointAssertiveAlert(
                                    announcement = teleport.error ?: teleport.statusText,
                                    mergeDescendants = false,
                                )
                            } else {
                                Modifier.linkpointPoliteStatus()
                            },
                        )
                    }
                    if (!isFailed) {
                        Text(
                            text = "$percent%",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = cs.primary,
                            ),
                        )
                    }
                    TextButton(
                        onClick = onCancel,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = if (isFailed) "Dismiss" else "Cancel",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                // Compact determinate progress bar
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(cs.surfaceVariant)
                        .semantics(
                            properties = AccessibleControlsDefaults.buildDeterminateProgressSemantics(percent),
                        ),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(fraction = (percent / 100f).coerceIn(0f, 1f))
                            .background(if (isFailed) errColor else cs.primary),
                    )
                }

                // Compact milestone chips row (Resolve · Contact · Prepare · Arrive)
                if (!isFailed) {
                    Spacer(Modifier.height(6.dp))
                    val milestoneThresholds = TELEPORT_MILESTONES.map { it.minPercent }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TELEPORT_MILESTONES.forEachIndexed { index, stage ->
                            val reached = percent >= stage.minPercent
                            val milestoneState = AccessibleControlsDefaults.resolveTeleportMilestoneState(
                                milestoneIndex = index,
                                milestoneThresholds = milestoneThresholds,
                                percent = percent,
                                isFailed = false,
                            )
                            val milestoneColors = AccessibleControlsDefaults.resolveTeleportMilestoneColors(
                                reached = reached,
                                isFailed = false,
                                surface = cs.surface,
                                surfaceVariant = cs.surfaceVariant,
                                onSurface = cs.onSurface,
                                onSurfaceVariant = cs.onSurfaceVariant,
                                primary = cs.primary,
                                error = errColor,
                                outlineVariant = cs.outlineVariant,
                            )
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .semantics(
                                        mergeDescendants = true,
                                        properties = AccessibleControlsDefaults.buildMilestoneSemantics(
                                            label = stage.label,
                                            state = milestoneState,
                                        ),
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    imageVector = stage.icon,
                                    contentDescription = null,
                                    tint = milestoneColors.iconTint,
                                    modifier = Modifier.size(12.dp),
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(
                                    text = stage.label,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = if (reached) FontWeight.SemiBold else FontWeight.Normal,
                                        fontSize = 10.sp,
                                        color = milestoneColors.textTint,
                                    ),
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    modifier = Modifier.clearAndSetSemantics {},
                                )
                            }
                        }
                    }
                } else {
                    val errorMessage = teleport.error
                    if (!errorMessage.isNullOrBlank() && errorMessage != teleport.statusText) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodySmall.copy(color = cs.onErrorContainer),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = onRetry,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = cs.primary,
                                contentColor = cs.onPrimary,
                            ),
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Text("Retry", fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = onRetryHome,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp),
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Text("Home", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}
