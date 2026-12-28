package app.linkpoint.viewer.data

import app.linkpoint.core.net.ChatType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.util.UUID

/**
 * Saved one-tap LSL channel command macro persisted across app sessions.
 */
data class LslChannelMacro(
    val id: String,
    val label: String,
    val channel: Int,
    val payload: String,
    val chatType: Int = ChatType.NORMAL,
) {
    /** Display text used on compact macro chips. */
    val displayLabel: String
        get() = label.trim().ifEmpty { "/$channel $payload" }

    companion object {
        const val MAX_MACROS: Int = 32

        private val json = Json { ignoreUnknownKeys = true }

        fun create(
            label: String,
            channel: Int,
            payload: String,
            chatType: Int = ChatType.NORMAL,
            id: String = UUID.randomUUID().toString(),
        ): LslChannelMacro {
            val cleanPayload = payload.trim()
            val cleanLabel = label.trim().ifEmpty { "/$channel $cleanPayload" }
            val normalizedChatType = when (chatType) {
                ChatType.WHISPER, ChatType.NORMAL, ChatType.SHOUT -> chatType
                else -> ChatType.NORMAL
            }
            return LslChannelMacro(
                id = id.ifBlank { UUID.randomUUID().toString() },
                label = cleanLabel,
                channel = channel,
                payload = cleanPayload,
                chatType = normalizedChatType,
            )
        }

        fun encodeJson(macros: List<LslChannelMacro>): String {
            val arr = buildJsonArray {
                macros.take(MAX_MACROS).forEach { macro ->
                    add(
                        buildJsonObject {
                            val _ = put("id", JsonPrimitive(macro.id))
                            val _ = put("label", JsonPrimitive(macro.label))
                            val _ = put("channel", JsonPrimitive(macro.channel))
                            val _ = put("payload", JsonPrimitive(macro.payload))
                            val _ = put("chatType", JsonPrimitive(macro.chatType))
                        },
                    )
                }
            }
            return arr.toString()
        }

        fun decodeJson(raw: String?): List<LslChannelMacro> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val arr = json.parseToJsonElement(raw) as? JsonArray ?: return emptyList()
                val out = ArrayList<LslChannelMacro>(arr.size.coerceAtMost(MAX_MACROS))
                val seenIds = HashSet<String>()
                for (i in arr.indices) {
                    if (out.size >= MAX_MACROS) break
                    val obj = arr[i] as? JsonObject ?: continue
                    val payload = (obj["payload"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    if (payload.isEmpty()) continue
                    val channel = (obj["channel"] as? JsonPrimitive)?.intOrNull ?: continue
                    val id = (obj["id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                        .ifEmpty { "macro-$i-$channel" }
                    if (!seenIds.add(id)) continue
                    val label = (obj["label"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                        .ifEmpty { "/$channel $payload" }
                    val chatType = when (val ct = (obj["chatType"] as? JsonPrimitive)?.intOrNull ?: ChatType.NORMAL) {
                        ChatType.WHISPER, ChatType.NORMAL, ChatType.SHOUT -> ct
                        else -> ChatType.NORMAL
                    }
                    out += LslChannelMacro(
                        id = id,
                        label = label,
                        channel = channel,
                        payload = payload,
                        chatType = chatType,
                    )
                }
                out
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}
