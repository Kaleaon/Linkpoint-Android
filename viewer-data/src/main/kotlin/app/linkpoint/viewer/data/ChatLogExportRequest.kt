package app.linkpoint.viewer.data

import java.io.OutputStream

/** Immutable account identity captured when the chat log sheet opens. */
data class ChatLogAccountScope(
    val accountKey: String,
    val legacyAccountKey: String,
    val accountLabel: String,
)

/** Snapshot of user-approved export scope and filters, kept across a delayed document picker result. */
data class ChatLogExportRequest(
    val account: ChatLogAccountScope,
    val query: String,
    val channelKey: String,
    val channelLabel: String,
    val icOnly: Boolean,
    val startTimestampMs: Long?,
    val endTimestampMs: Long? = null,
) {
    fun write(store: ChatLogStore, output: OutputStream, currentAccount: ChatLogAccountScope): Int {
        check(account == currentAccount) { "Chat log account changed" }
        return store.exportPlainText(
            accountKey = account.accountKey,
            legacyAccountKey = account.legacyAccountKey,
            accountLabel = account.accountLabel,
            output = output,
            query = query,
            channelKey = channelKey,
            channelLabel = channelLabel,
            icOnly = icOnly,
            startTimestampMs = startTimestampMs,
            endTimestampMs = endTimestampMs,
        )
    }
}
