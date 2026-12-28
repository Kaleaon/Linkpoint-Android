package app.linkpoint.viewer.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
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

    companion object {
        private val codecJson = Json {
            ignoreUnknownKeys = true
        }

        /** Encodes compact request metadata for `rememberSaveable` / `Bundle` persistence. */
        fun encodeMetadata(request: ChatLogExportRequest): String = codecJson.encodeToString(
            ChatLogExportRequestPayload.serializer(),
            ChatLogExportRequestPayload(
                accountKey = request.account.accountKey,
                legacyAccountKey = request.account.legacyAccountKey,
                accountLabel = request.account.accountLabel,
                query = request.query,
                channelKey = request.channelKey,
                channelLabel = request.channelLabel,
                icOnly = request.icOnly,
                startTimestampMs = request.startTimestampMs,
                endTimestampMs = request.endTimestampMs,
            ),
        )

        /** Decodes compact request metadata previously produced by [encodeMetadata], or `null` if malformed. */
        fun decodeMetadata(encoded: String): ChatLogExportRequest? = runCatching {
            val payload = codecJson.decodeFromString(ChatLogExportRequestPayload.serializer(), encoded)
            ChatLogExportRequest(
                account = ChatLogAccountScope(
                    accountKey = payload.accountKey,
                    legacyAccountKey = payload.legacyAccountKey,
                    accountLabel = payload.accountLabel,
                ),
                query = payload.query,
                channelKey = payload.channelKey,
                channelLabel = payload.channelLabel,
                icOnly = payload.icOnly,
                startTimestampMs = payload.startTimestampMs,
                endTimestampMs = payload.endTimestampMs,
            )
        }.getOrNull()
    }
}

@Serializable
private data class ChatLogExportRequestPayload(
    val accountKey: String,
    val legacyAccountKey: String,
    val accountLabel: String,
    val query: String,
    val channelKey: String,
    val channelLabel: String,
    val icOnly: Boolean,
    val startTimestampMs: Long? = null,
    val endTimestampMs: Long? = null,
)
