package app.linkpoint.viewer.data

import app.linkpoint.core.mcp.AutomationScheduleWindow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

/** Delivery mode for incoming group chat messages and group notices. */
enum class GroupNotificationDeliveryMode(val wireValue: String) {
    /** Alert immediately on every eligible group message or notice. */
    ALL("all"),

    /** Alert only when the message matches an explicit avatar mention or watched keyword. */
    MENTIONS_AND_KEYWORDS("mentions_and_keywords"),

    /** Suppress immediate alerts and batch routine messages into a periodic summary notification. */
    BATCHED_DIGEST("batched_digest"),

    /** Suppress all foreground chimes, spoken readouts, and background notifications. */
    MUTED("muted"),
    ;

    companion object {
        fun fromWireValue(raw: String?): GroupNotificationDeliveryMode = entries.firstOrNull {
            it.wireValue.equals(raw?.trim(), ignoreCase = true) ||
                it.name.equals(raw?.trim(), ignoreCase = true)
        } ?: ALL
    }
}

/**
 * Structured per-group notification rule persisted per grid scope in [Prefs].
 *
 * All suppressed or batched messages remain visible in the live group chat transcript and unread
 * counters; this rule governs chimes, spoken readouts, and background push alerts only.
 */
data class GroupNotificationRule(
    val deliveryMode: GroupNotificationDeliveryMode = GroupNotificationDeliveryMode.ALL,
    val snoozedUntilMs: Long? = null,
    val quietHours: AutomationScheduleWindow? = null,
    val allowMentionsDuringQuietHours: Boolean = true,
    val digestIntervalMinutes: Int = DEFAULT_DIGEST_INTERVAL_MINUTES,
    val positiveKeywords: String = "",
    val negativeKeywords: String = "",
) {
    /** Returns `true` when this rule has an active persisted temporary snooze at [nowMs]. */
    fun isSnoozedAt(nowMs: Long): Boolean = snoozedUntilMs != null && snoozedUntilMs > nowMs

    /** Returns `true` when this rule matches the default unconfigured state (and need not be stored). */
    fun isDefault(): Boolean = deliveryMode == GroupNotificationDeliveryMode.ALL &&
        snoozedUntilMs == null &&
        quietHours == null &&
        allowMentionsDuringQuietHours &&
        digestIntervalMinutes == DEFAULT_DIGEST_INTERVAL_MINUTES &&
        positiveKeywords.isBlank() &&
        negativeKeywords.isBlank()

    /** Clears an expired temporary snooze timestamp while preserving all other rule fields. */
    fun pruneExpiredSnooze(nowMs: Long): GroupNotificationRule = if (snoozedUntilMs != null && snoozedUntilMs <= nowMs) {
        copy(snoozedUntilMs = null)
    } else {
        this
    }

    /** Normalizes interval bounds and whitespace for deterministic persistence. */
    fun normalized(nowMs: Long = Long.MIN_VALUE): GroupNotificationRule {
        val prunedSnooze = snoozedUntilMs?.takeIf { it > 0L && it > nowMs }
        return copy(
            snoozedUntilMs = prunedSnooze,
            digestIntervalMinutes = sanitizeDigestIntervalMinutes(digestIntervalMinutes),
            positiveKeywords = positiveKeywords.trim(),
            negativeKeywords = negativeKeywords.trim(),
        )
    }

    /**
     * Projects this rule onto legacy [PersistedGroupSilence] for backward-compatible observers
     * (active timed snooze takes precedence over [GroupNotificationDeliveryMode.MUTED]).
     */
    fun toLegacySilenceOrNull(nowMs: Long): PersistedGroupSilence? = when {
        isSnoozedAt(nowMs) -> PersistedGroupSilence.SnoozedUntil(snoozedUntilMs!!)
        deliveryMode == GroupNotificationDeliveryMode.MUTED -> PersistedGroupSilence.Indefinite
        else -> null
    }

    companion object {
        const val DEFAULT_DIGEST_INTERVAL_MINUTES: Int = 30
        val DIGEST_INTERVAL_OPTIONS_MINUTES: List<Int> = listOf(15, 30, 60)
        val DEFAULT_QUIET_HOURS: AutomationScheduleWindow = AutomationScheduleWindow(
            startMinuteOfDay = 22 * 60,
            endMinuteOfDay = 8 * 60,
            daysOfWeek = setOf(1, 2, 3, 4, 5),
        )

        fun sanitizeDigestIntervalMinutes(minutes: Int): Int = minutes.coerceIn(5, 240)
    }
}

/**
 * Combined reactive state for per-group notification rules and session-only until-relog snoozes.
 */
data class GroupNotificationRulesState(
    val persisted: Map<UUID, GroupNotificationRule> = emptyMap(),
    val untilRelog: Set<UUID> = emptySet(),
) {
    /** Returns the persisted rule for [groupId] (or default [GroupNotificationRule]). */
    fun ruleFor(groupId: UUID): GroupNotificationRule = persisted[groupId] ?: GroupNotificationRule()

    /** Returns `true` if [groupId] has an active until-relog or timed snooze at [nowMs]. */
    fun isTemporarilySnoozed(groupId: UUID, nowMs: Long): Boolean = groupId in untilRelog || persisted[groupId]?.isSnoozedAt(nowMs) == true

    /**
     * Returns the legacy [GroupSilenceRule] projection for [groupId] at [nowMs]:
     * active timed snooze, until-relog snooze, or indefinite mute (`MUTED`).
     */
    fun activeSilenceRuleFor(groupId: UUID, nowMs: Long): GroupSilenceRule? {
        if (groupId in untilRelog) return GroupSilenceRule.UntilRelog
        val rule = persisted[groupId] ?: return null
        return when {
            rule.isSnoozedAt(nowMs) -> GroupSilenceRule.SnoozedUntil(rule.snoozedUntilMs!!)
            rule.deliveryMode == GroupNotificationDeliveryMode.MUTED -> GroupSilenceRule.Indefinite
            else -> null
        }
    }

    fun hasExpiredSnoozes(nowMs: Long): Boolean = persisted.values.any { it.snoozedUntilMs != null && it.snoozedUntilMs <= nowMs }

    fun pruneExpired(nowMs: Long): GroupNotificationRulesState {
        if (!hasExpiredSnoozes(nowMs)) return this
        val next = LinkedHashMap<UUID, GroupNotificationRule>(persisted.size)
        for ((id, rule) in persisted) {
            val pruned = rule.pruneExpiredSnooze(nowMs)
            if (!pruned.isDefault()) {
                next[id] = pruned
            }
        }
        return copy(persisted = next)
    }

    /** Derives the legacy [GroupChatSilenceState] projection for existing consumers. */
    fun toLegacySilenceState(nowMs: Long = Long.MIN_VALUE): GroupChatSilenceState {
        val legacyPersisted = LinkedHashMap<UUID, PersistedGroupSilence>()
        for ((id, rule) in persisted) {
            val legacy = rule.toLegacySilenceOrNull(nowMs)
            if (legacy != null) {
                legacyPersisted[id] = legacy
            }
        }
        return GroupChatSilenceState(
            persisted = legacyPersisted,
            untilRelog = untilRelog,
        )
    }
}

@Serializable
private data class SerializedGroupNotificationRule(
    val groupId: String,
    val deliveryMode: String = GroupNotificationDeliveryMode.ALL.wireValue,
    val snoozedUntilMs: Long? = null,
    val quietHours: String? = null,
    val allowMentionsDuringQuietHours: Boolean = true,
    val digestIntervalMinutes: Int = GroupNotificationRule.DEFAULT_DIGEST_INTERVAL_MINUTES,
    val positiveKeywords: String = "",
    val negativeKeywords: String = "",
)

/**
 * Deterministic JSON codec for persisted per-group notification rules plus lossless migration
 * from legacy [PersistedGroupSilence] maps.
 */
object GroupNotificationRulesCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }

    fun encode(
        rules: Map<UUID, GroupNotificationRule>,
        nowMs: Long = Long.MIN_VALUE,
    ): String {
        if (rules.isEmpty()) return ""
        val entries = rules.entries
            .asSequence()
            .filter { (id, _) -> id.mostSignificantBits != 0L || id.leastSignificantBits != 0L }
            .mapNotNull { (id, rule) ->
                val normalized = rule.normalized(nowMs)
                if (normalized.isDefault()) {
                    null
                } else {
                    SerializedGroupNotificationRule(
                        groupId = id.toString(),
                        deliveryMode = normalized.deliveryMode.wireValue,
                        snoozedUntilMs = normalized.snoozedUntilMs,
                        quietHours = normalized.quietHours?.format(),
                        allowMentionsDuringQuietHours = normalized.allowMentionsDuringQuietHours,
                        digestIntervalMinutes = normalized.digestIntervalMinutes,
                        positiveKeywords = normalized.positiveKeywords,
                        negativeKeywords = normalized.negativeKeywords,
                    )
                }
            }
            .sortedBy { it.groupId }
            .toList()
        if (entries.isEmpty()) return ""
        return json.encodeToString(entries)
    }

    fun decode(
        raw: String?,
        nowMs: Long = Long.MIN_VALUE,
    ): Map<UUID, GroupNotificationRule> {
        val text = raw.orEmpty().trim()
        if (text.isEmpty()) return emptyMap()
        val parsed = runCatching {
            json.decodeFromString<List<SerializedGroupNotificationRule>>(text)
        }.getOrNull() ?: return emptyMap()
        val result = LinkedHashMap<UUID, GroupNotificationRule>(parsed.size)
        for (entry in parsed) {
            val groupId = runCatching { UUID.fromString(entry.groupId.trim()) }.getOrNull()
                ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
                ?: continue
            val quietWindow = entry.quietHours?.takeIf { it.isNotBlank() }?.let(AutomationScheduleWindow::parse)
            val rule = GroupNotificationRule(
                deliveryMode = GroupNotificationDeliveryMode.fromWireValue(entry.deliveryMode),
                snoozedUntilMs = entry.snoozedUntilMs,
                quietHours = quietWindow,
                allowMentionsDuringQuietHours = entry.allowMentionsDuringQuietHours,
                digestIntervalMinutes = GroupNotificationRule.sanitizeDigestIntervalMinutes(entry.digestIntervalMinutes),
                positiveKeywords = entry.positiveKeywords,
                negativeKeywords = entry.negativeKeywords,
            ).normalized(nowMs)
            if (!rule.isDefault()) {
                result[groupId] = rule
            }
        }
        return result
    }

    /**
     * Migrates legacy [PersistedGroupSilence] entries losslessly into [GroupNotificationRule]:
     * - [PersistedGroupSilence.Indefinite] -> [GroupNotificationDeliveryMode.MUTED]
     * - [PersistedGroupSilence.SnoozedUntil] -> [GroupNotificationDeliveryMode.ALL] with [GroupNotificationRule.snoozedUntilMs]
     */
    fun migrateFromLegacySilence(
        legacy: Map<UUID, PersistedGroupSilence>,
        nowMs: Long = Long.MIN_VALUE,
    ): Map<UUID, GroupNotificationRule> {
        if (legacy.isEmpty()) return emptyMap()
        val migrated = LinkedHashMap<UUID, GroupNotificationRule>(legacy.size)
        for ((groupId, silence) in legacy) {
            if (groupId.mostSignificantBits == 0L && groupId.leastSignificantBits == 0L) continue
            if (!silence.isActiveAt(nowMs)) continue
            migrated[groupId] = when (silence) {
                PersistedGroupSilence.Indefinite -> GroupNotificationRule(
                    deliveryMode = GroupNotificationDeliveryMode.MUTED,
                )

                is PersistedGroupSilence.SnoozedUntil -> GroupNotificationRule(
                    deliveryMode = GroupNotificationDeliveryMode.ALL,
                    snoozedUntilMs = silence.expiresAtMs,
                )
            }
        }
        return migrated
    }
}
