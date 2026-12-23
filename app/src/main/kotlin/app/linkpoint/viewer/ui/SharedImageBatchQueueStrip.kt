package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.themedEnabledState

internal enum class QueuedUploadStatus {
    PENDING,
    UPLOADED,
    SKIPPED,
}

internal data class QueuedUploadImage(
    val id: Int,
    val filePath: String,
    val displayName: String,
    val status: QueuedUploadStatus = QueuedUploadStatus.PENDING,
)

@Composable
internal fun SharedImageBatchQueueStrip(
    queue: List<QueuedUploadImage>,
    activeIndex: Int,
    thumbnails: Map<Int, Bitmap>,
    busy: Boolean,
    onSelectIndex: (Int) -> Unit,
    onSkipCurrent: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val processedCount = queue.count { it.status != QueuedUploadStatus.PENDING }
    val currentPending = queue.getOrNull(activeIndex)?.status == QueuedUploadStatus.PENDING

    Surface(
        shape = MaterialTheme.shapes.small,
        color = cs.surfaceContainerLow,
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.65f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("upload_batch_queue_strip"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(
                        R.string.inbound_share_queue_progress,
                        (activeIndex + 1).coerceAtMost(queue.size),
                        queue.size,
                        processedCount,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    modifier = Modifier.weight(1f).testTag("upload_queue_progress_label"),
                )
                if (currentPending) {
                    ThemedButton(
                        onClick = onSkipCurrent,
                        enabled = !busy,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("upload_queue_skip_btn"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SkipNext,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.inbound_share_queue_skip))
                    }
                }
            }

            FocusableHorizontalStrip(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                queue.forEachIndexed { idx, item ->
                    val isSelected = idx == activeIndex && item.status == QueuedUploadStatus.PENDING
                    val borderColor = when {
                        isSelected -> cs.primary
                        item.status == QueuedUploadStatus.UPLOADED -> lp.ok
                        else -> cs.outlineVariant
                    }
                    val bgColor = when {
                        isSelected -> cs.subtleContainerTint(ContainerTone.PRIMARY)
                        item.status == QueuedUploadStatus.SKIPPED -> cs.surfaceContainerHighest.copy(alpha = 0.5f)
                        else -> cs.surfaceContainer
                    }
                    val canSelectItem = !busy && item.status == QueuedUploadStatus.PENDING
                    Row(
                        modifier = Modifier
                            .stripFocusableItem()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .themedEnabledState(canSelectItem)
                            .clip(MaterialTheme.shapes.small)
                            .background(bgColor)
                            .border(if (isSelected) 2.dp else 1.dp, borderColor, MaterialTheme.shapes.small)
                            .audioClickable(
                                enabled = canSelectItem,
                                role = Role.Button,
                            ) { onSelectIndex(idx) }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("upload_queue_item_$idx"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        val thumb = thumbnails[item.id]
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(MaterialTheme.shapes.extraSmall)
                                .background(cs.surfaceContainerHighest),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (thumb != null) {
                                Image(
                                    bitmap = thumb.asImageBitmap(),
                                    contentDescription = item.displayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.Image,
                                    contentDescription = null,
                                    tint = cs.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            if (item.status == QueuedUploadStatus.UPLOADED) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = stringResource(R.string.inbound_share_queue_uploaded_cd),
                                    tint = lp.ok,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        Text(
                            text = item.displayName,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (item.status == QueuedUploadStatus.SKIPPED) cs.onSurfaceVariant else cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 96.dp),
                        )
                    }
                }
            }
        }
    }
}
