package app.linkpoint.viewer.data

import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationPayload
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.RegionRestartAlertParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.util.Locale

/**
 * Persisted record of a non-critical simulator or object alert suppressed via
 * "Don't show this again".
 */
data class IgnoredAlertRecord(
    val alertKey: String,
    val label: String,
    val senderIsObject: Boolean = false,
    val ignoredAtMs: Long,
) {
    companion object {
        const val MAX_RECORDS: Int = 128
        private const val MAX_LABEL_CHARS: Int = 80
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Returns true if [record] is eligible to be suppressed with "Don't show this again".
         * Region restart warnings and caution alerts are strictly exempt and can never be muted.
         */
        fun canSuppress(record: NotificationRecord): Boolean {
            if (record.kind != NotificationKind.SIMULATOR_ALERT) return false
            if (record.requiresCaution) return false
            if (record.payload is NotificationPayload.RegionRestart) return false
            if (RegionRestartAlertParser.isRestartMessage(record.title, record.body)) return false
            return true
        }

        /**
         * Derives a deterministic, restart-stable suppression key from [record]'s source and message
         * content so recurring occurrences of the same alert match regardless of per-event [NotificationRecord.id].
         */
        fun alertKeyFor(record: NotificationRecord): String {
            val sourceKind = if (record.senderIsObject) "object" else "simulator"
            val sourceIdentity = record.senderId?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
                ?: normalizeSegment(record.subtitle)
            val normalizedTitle = normalizeSegment(record.title)
            val normalizedBody = normalizeSegment(record.body)
            return "$sourceKind|$sourceIdentity|$normalizedTitle|$normalizedBody"
        }

        /** Computes a concise, human-readable title for [record] when shown in Settings. */
        fun defaultLabelFor(record: NotificationRecord): String {
            val subtitle = cleanSingleLine(record.subtitle)
            if (subtitle.isNotEmpty()) return truncateLabel(subtitle)
            val title = cleanSingleLine(record.title)
            if (title.isNotEmpty() &&
                !title.equals("Simulator Alert", ignoreCase = true) &&
                !title.equals("Object Alert", ignoreCase = true)
            ) {
                return truncateLabel(title)
            }
            val body = cleanSingleLine(record.body)
            if (body.isNotEmpty()) return truncateLabel(body)
            return title.ifEmpty { if (record.senderIsObject) "Object Alert" else "Simulator Alert" }
        }

        /** Builds an [IgnoredAlertRecord] from [record], or returns `null` if [record] cannot be suppressed. */
        fun fromNotificationRecord(
            record: NotificationRecord,
            ignoredAtMs: Long,
            displayLabel: String? = null,
        ): IgnoredAlertRecord? {
            if (!canSuppress(record)) return null
            val resolvedLabel = displayLabel?.let(::cleanSingleLine)?.takeIf { it.isNotEmpty() }
                ?.let(::truncateLabel)
                ?: defaultLabelFor(record)
            return IgnoredAlertRecord(
                alertKey = alertKeyFor(record),
                label = resolvedLabel,
                senderIsObject = record.senderIsObject,
                ignoredAtMs = ignoredAtMs.coerceAtLeast(0L),
            )
        }

        fun encodeJson(records: List<IgnoredAlertRecord>): String {
            val arr = buildJsonArray {
                records.take(MAX_RECORDS).forEach { record ->
                    add(
                        buildJsonObject {
                            val _ = put("alertKey", JsonPrimitive(record.alertKey))
                            val _ = put("label", JsonPrimitive(record.label))
                            val _ = put("senderIsObject", JsonPrimitive(record.senderIsObject))
                            val _ = put("ignoredAtMs", JsonPrimitive(record.ignoredAtMs))
                        },
                    )
                }
            }
            return arr.toString()
        }

        fun decodeJson(raw: String?): List<IgnoredAlertRecord> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val arr = json.parseToJsonElement(raw) as? JsonArray ?: return emptyList()
                val out = ArrayList<IgnoredAlertRecord>(arr.size.coerceAtMost(MAX_RECORDS))
                val seenKeys = HashSet<String>()
                for (i in arr.indices) {
                    if (out.size >= MAX_RECORDS) break
                    val obj = arr[i] as? JsonObject ?: continue
                    val alertKey = (obj["alertKey"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    if (alertKey.isEmpty() || !seenKeys.add(alertKey)) continue
                    val senderIsObject = (obj["senderIsObject"] as? JsonPrimitive)?.booleanOrNull ?: false
                    val rawLabel = (obj["label"] as? JsonPrimitive)?.contentOrNull?.let(::cleanSingleLine).orEmpty()
                    val label = if (rawLabel.isNotEmpty()) {
                        truncateLabel(rawLabel)
                    } else if (senderIsObject) {
                        "Object Alert"
                    } else {
                        "Simulator Alert"
                    }
                    val ignoredAtMs = ((obj["ignoredAtMs"] as? JsonPrimitive)?.longOrNull ?: 0L).coerceAtLeast(0L)
                    out += IgnoredAlertRecord(
                        alertKey = alertKey,
                        label = label,
                        senderIsObject = senderIsObject,
                        ignoredAtMs = ignoredAtMs,
                    )
                }
                out
            } catch (_: Exception) {
                emptyList()
            }
        }

        private fun normalizeSegment(value: String): String = cleanSingleLine(value).lowercase(Locale.ROOT)

        private fun cleanSingleLine(value: String): String = value.trim().replace(WHITESPACE_REGEX, " ")

        private fun truncateLabel(value: String): String {
            if (value.length <= MAX_LABEL_CHARS) return value
            return value.take(MAX_LABEL_CHARS - 1).trimEnd() + "…"
        }
    }
}
