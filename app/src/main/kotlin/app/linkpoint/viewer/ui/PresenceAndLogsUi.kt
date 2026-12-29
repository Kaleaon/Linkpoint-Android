package app.linkpoint.viewer.ui

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.FileProvider
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import java.io.File
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal val chatLogTimeFmt: DateTimeFormatter =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)

/** Returns the Material icon representing [PresenceStatus]. */
internal fun PresenceStatus.icon(): ImageVector = when (this) {
    PresenceStatus.ONLINE -> LinkpointIcons.Status.CheckCircle
    PresenceStatus.AWAY -> LinkpointIcons.Status.PresenceAway
    PresenceStatus.BUSY -> LinkpointIcons.Status.DoNotDisturb
}

/**
 * Searchable, per-account app-private Chat & IM log history sheet with channel filters,
 * SAF plain-text export (`CreateDocument`), and Android Share sheet support.
 */
internal enum class ChatLogTimeWindow(val durationMs: Long?) {
    ALL(null),
    LAST_HOUR(60L * 60L * 1000L),
    LAST_3_HOURS(3L * 60L * 60L * 1000L),
    LAST_24_HOURS(24L * 60L * 60L * 1000L),
}

internal fun buildChatLogShareIntent(
    context: Context,
    uri: Uri,
    subject: String,
    chooserTitle: CharSequence? = null,
    addNewTaskFlag: Boolean = context !is Activity,
): Intent {
    val resolvedChooserTitle =
        chooserTitle ?: context.getString(R.string.social_logs_share_chooser_title)
    val shareIntent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, resolvedChooserTitle, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    return Intent.createChooser(shareIntent, resolvedChooserTitle).apply {
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (addNewTaskFlag) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}

internal const val CHAT_LOG_CHANNELS_MAX_INLINE = 6

/**
 * Splits [ChatLogHistorySheet] channel entries into bounded inline chips (capped at [maxInline])
 * and overflow entries for [ThemedOverflowActionMenu], always keeping both
 * [ChatLogStore.CHANNEL_ALL] and [selectedChannel] visible inline when present.
 */
internal fun partitionChatLogChannelIndices(
    channels: List<Pair<String, String>>,
    selectedChannel: String,
    maxInline: Int = CHAT_LOG_CHANNELS_MAX_INLINE,
): PartitionedSwitcherIndices {
    val totalCount = channels.size
    if (totalCount <= 0) {
        return PartitionedSwitcherIndices(inline = emptyList(), overflow = emptyList())
    }
    val allIndices = (0 until totalCount).toList()
    if (maxInline <= 0 || totalCount <= maxInline) {
        return PartitionedSwitcherIndices(inline = allIndices, overflow = emptyList())
    }
    val allChannelIndex = channels.indexOfFirst { it.first == ChatLogStore.CHANNEL_ALL }.takeIf { it >= 0 }
    val selectedIndex = channels.indexOfFirst { it.first == selectedChannel }.takeIf { it >= 0 }
    val pinned = buildList {
        if (allChannelIndex != null) add(allChannelIndex)
        if (selectedIndex != null && selectedIndex != allChannelIndex) add(selectedIndex)
    }
    val inline = allIndices.take(maxInline).toMutableList()
    for (pinnedIdx in pinned) {
        if (pinnedIdx !in inline) {
            val replacePos = inline.indexOfLast { it !in pinned }
            if (replacePos >= 0) {
                inline[replacePos] = pinnedIdx
            }
        }
    }
    val inlineSet = inline.toSet()
    val overflow = allIndices.filterNot { it in inlineSet }
    return PartitionedSwitcherIndices(inline = inline, overflow = overflow)
}

/**
 * Ensures `cacheDir/shared` exists and sweeps expired FileProvider export files before writing a
 * new chat log share export.
 */
internal fun prepareSharedChatExportDir(
    cacheDir: File,
    nowMs: Long = System.currentTimeMillis(),
): File {
    val sharedDir = File(cacheDir, "shared").apply {
        val _ = mkdirs()
    }
    val _ = app.linkpoint.viewer.diagnostics.AutoBugReporter.sweepExpiredSharedExports(
        sharedDir = sharedDir,
        nowMs = nowMs,
    )
    return sharedDir
}
