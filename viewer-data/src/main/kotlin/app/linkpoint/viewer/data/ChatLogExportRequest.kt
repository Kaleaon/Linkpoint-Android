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

    /** Encodes compact request metadata into a Bundle-safe JSON string for `rememberSaveable`. */
    fun encodeMetadata(): String = METADATA_JSON.encodeToString(
        ChatLogExportRequestWire.serializer(),
        ChatLogExportRequestWire(
            accountKey = account.accountKey,
            legacyAccountKey = account.legacyAccountKey,
            accountLabel = account.accountLabel,
            query = query,
            channelKey = channelKey,
            channelLabel = channelLabel,
            icOnly = icOnly,
            startTimestampMs = startTimestampMs,
            endTimestampMs = endTimestampMs,
        ),
    )

    companion object {
        private val METADATA_JSON: Json = Json {
            ignoreUnknownKeys = true
        }

        /** Decodes a compact metadata string created by [encodeMetadata], or returns `null` if invalid. */
        fun decodeMetadata(raw: String?): ChatLogExportRequest? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val wire = METADATA_JSON.decodeFromString(ChatLogExportRequestWire.serializer(), raw)
                ChatLogExportRequest(
                    account = ChatLogAccountScope(
                        accountKey = wire.accountKey,
                        legacyAccountKey = wire.legacyAccountKey,
                        accountLabel = wire.accountLabel,
                    ),
                    query = wire.query,
                    channelKey = wire.channelKey,
                    channelLabel = wire.channelLabel,
                    icOnly = wire.icOnly,
                    startTimestampMs = wire.startTimestampMs,
                    endTimestampMs = wire.endTimestampMs,
                )
            }.getOrNull()
        }
    }
}

@Serializable
private data class ChatLogExportRequestWire(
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
