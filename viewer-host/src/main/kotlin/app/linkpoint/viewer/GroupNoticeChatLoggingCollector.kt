package app.linkpoint.viewer

import app.linkpoint.core.ReconnectRestoreWatermark
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.viewer.data.ChatLogRecord
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/**
 * Collects live [groupNotices] emissions, persists non-restored notices to the chat log when
 * [chatLogsEnabled] is active, and forwards them to [onIncomingGroupNotice].
 *
 * Seeds `seenNoticeIds` from [reconnectRestoreWatermark] before scanning each non-empty emission so
 * notices replayed from a reconnect snapshot do not append duplicate chat log entries or trigger
 * duplicate background notifications while live notices arriving in the same or later emissions
 * continue to be logged and forwarded.
 */
internal suspend fun collectGroupNoticeChatLogging(
    groupNotices: StateFlow<List<GroupNotice>>,
    reconnectRestoreWatermark: StateFlow<ReconnectRestoreWatermark>,
    chatLogsEnabled: () -> Boolean,
    activeAccountKey: () -> String,
    legacyActiveAccountKey: () -> String?,
    appendChatLog: (accountKey: String, record: ChatLogRecord, legacyAccountKey: String?) -> Unit,
    onIncomingGroupNotice: (GroupNotice) -> Unit,
) {
    val seenNoticeIds = HashSet<UUID>()
    var firstEmission = true
    groupNotices.collect { notices ->
        if (notices.isEmpty()) {
            seenNoticeIds.clear()
            firstEmission = false
            return@collect
        }
        if (firstEmission) {
            firstEmission = false
            for (notice in notices) {
                val _ = seenNoticeIds.add(notice.id)
            }
            return@collect
        }
        val restoredNoticeIds = reconnectRestoreWatermark.value.restoredNoticeIds
        if (restoredNoticeIds.isNotEmpty()) {
            val _ = seenNoticeIds.addAll(restoredNoticeIds)
        }
        val account = activeAccountKey()
        val legacyAccount = legacyActiveAccountKey()
        for (notice in notices) {
            if (!seenNoticeIds.add(notice.id)) continue
            if (chatLogsEnabled()) {
                val groupLabel = notice.groupName.takeIf { it.isNotBlank() && it != "—" } ?: "Group"
                val logText = buildString {
                    if (notice.subject.isNotBlank()) append("[Notice] ").append(notice.subject.trim())
                    if (notice.body.isNotBlank()) {
                        if (isNotEmpty()) append(" — ")
                        append(notice.body.trim())
                    }
                }
                if (logText.isNotEmpty()) {
                    appendChatLog(
                        account,
                        ChatLogRecord(
                            timestampMs = notice.timestampMs,
                            channelKey = "group_${notice.groupId}",
                            channelLabel = "Group · $groupLabel",
                            senderName = notice.senderName.ifBlank { groupLabel },
                            message = logText,
                            outgoing = false,
                        ),
                        legacyAccount,
                    )
                }
            }
            onIncomingGroupNotice(notice)
        }
    }
}
