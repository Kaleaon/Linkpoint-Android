package app.linkpoint.viewer.widgets

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.data.CachedFavoriteLandmark

/**
 * Per-instance configuration for [QuickActionsGlanceWidget], persisted via Glance's
 * [androidx.glance.state.PreferencesGlanceStateDefinition].
 *
 * Up to [WidgetInstancePrefs.MAX_QUICK_ACTION_SLOTS] combined routines and cached favorite
 * landmarks may be pinned per widget instance.
 */
data class QuickActionsWidgetConfig(
    val accountId: String = "",
    val pinnedRoutineIds: List<String> = emptyList(),
    val pinnedLandmarks: List<CachedFavoriteLandmark> = emptyList(),
    val configured: Boolean = false,
) {
    fun normalized(): QuickActionsWidgetConfig {
        val cleanAccount = accountId.trim()
        val uniqueRoutines = pinnedRoutineIds
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .take(WidgetInstancePrefs.MAX_QUICK_ACTION_SLOTS)
            .toList()
        val remainingSlots = (WidgetInstancePrefs.MAX_QUICK_ACTION_SLOTS - uniqueRoutines.size).coerceAtLeast(0)
        val uniqueLandmarks = pinnedLandmarks
            .asSequence()
            .mapNotNull(::sanitizeLandmark)
            .distinctBy { landmarkDedupKey(it) }
            .take(remainingSlots)
            .toList()
        return QuickActionsWidgetConfig(
            accountId = cleanAccount,
            pinnedRoutineIds = uniqueRoutines,
            pinnedLandmarks = uniqueLandmarks,
            configured = configured,
        )
    }

    val totalSlotCount: Int
        get() = pinnedRoutineIds.size + pinnedLandmarks.size

    companion object {
        internal fun sanitizeLandmark(landmark: CachedFavoriteLandmark): CachedFavoriteLandmark? {
            val cleanName = landmark.name.trim()
            val cleanRegion = landmark.regionName.trim()
            if (cleanName.isEmpty() || cleanRegion.isEmpty()) return null
            return CachedFavoriteLandmark(
                name = cleanName,
                regionName = cleanRegion,
                x = landmark.x.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY),
                y = landmark.y.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY),
                z = landmark.z.coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z),
            )
        }

        internal fun landmarkDedupKey(landmark: CachedFavoriteLandmark): String = "${landmark.regionName.lowercase()}|${landmark.x}|${landmark.y}|${landmark.z}|${landmark.name.lowercase()}"
    }
}

/**
 * Per-instance configuration for [EconomyGlanceWidget], persisted via Glance's
 * [androidx.glance.state.PreferencesGlanceStateDefinition].
 */
data class EconomyWidgetConfig(
    val accountId: String = "",
    val accountLabel: String = "",
    val privacyRedacted: Boolean = false,
    val configured: Boolean = false,
) {
    fun normalized(): EconomyWidgetConfig = copy(
        accountId = accountId.trim(),
        accountLabel = accountLabel.trim(),
    )
}

/**
 * Per-widget-instance preference keys and deterministic wire codecs backed by
 * [androidx.glance.state.PreferencesGlanceStateDefinition].
 */
object WidgetInstancePrefs {
    const val MAX_QUICK_ACTION_SLOTS: Int = 6

    val KEY_ACCOUNT_ID: Preferences.Key<String> = stringPreferencesKey("widget_account_id")
    val KEY_ACCOUNT_LABEL: Preferences.Key<String> = stringPreferencesKey("widget_account_label")
    val KEY_PINNED_ROUTINE_IDS: Preferences.Key<String> = stringPreferencesKey("widget_pinned_routine_ids")
    val KEY_PINNED_LANDMARKS: Preferences.Key<String> = stringPreferencesKey("widget_pinned_landmarks")
    val KEY_PRIVACY_REDACTED: Preferences.Key<Boolean> = booleanPreferencesKey("widget_privacy_redacted")
    val KEY_CONFIGURED: Preferences.Key<Boolean> = booleanPreferencesKey("widget_configured")

    fun encodeRoutineIds(ids: List<String>): String = ids
        .asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase() }
        .take(MAX_QUICK_ACTION_SLOTS)
        .joinToString("\n") { escape(it) }

    fun decodeRoutineIds(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lineSequence()
            .map { unescape(it).trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .take(MAX_QUICK_ACTION_SLOTS)
            .toList()
    }

    fun encodeLandmarks(landmarks: List<CachedFavoriteLandmark>): String = landmarks
        .asSequence()
        .mapNotNull(QuickActionsWidgetConfig::sanitizeLandmark)
        .distinctBy(QuickActionsWidgetConfig::landmarkDedupKey)
        .take(MAX_QUICK_ACTION_SLOTS)
        .joinToString("\n") { lm ->
            "${escape(lm.name)}|${escape(lm.regionName)}|${lm.x}|${lm.y}|${lm.z}"
        }

    fun decodeLandmarks(raw: String?): List<CachedFavoriteLandmark> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = ArrayList<CachedFavoriteLandmark>()
        val seen = HashSet<String>()
        for (line in raw.lineSequence()) {
            if (line.isBlank()) continue
            val parts = line.split('|')
            if (parts.size < 5) continue
            val name = unescape(parts[0]).trim()
            val region = unescape(parts[1]).trim()
            val x = parts[2].toIntOrNull() ?: continue
            val y = parts[3].toIntOrNull() ?: continue
            val z = parts[4].toIntOrNull() ?: continue
            val sanitized = QuickActionsWidgetConfig.sanitizeLandmark(
                CachedFavoriteLandmark(name = name, regionName = region, x = x, y = y, z = z),
            ) ?: continue
            val key = QuickActionsWidgetConfig.landmarkDedupKey(sanitized)
            if (seen.add(key)) {
                val _ = out.add(sanitized)
                if (out.size >= MAX_QUICK_ACTION_SLOTS) break
            }
        }
        return out
    }

    fun readQuickActionsConfig(prefs: Preferences): QuickActionsWidgetConfig = QuickActionsWidgetConfig(
        accountId = prefs[KEY_ACCOUNT_ID].orEmpty(),
        pinnedRoutineIds = decodeRoutineIds(prefs[KEY_PINNED_ROUTINE_IDS]),
        pinnedLandmarks = decodeLandmarks(prefs[KEY_PINNED_LANDMARKS]),
        configured = prefs[KEY_CONFIGURED] ?: false,
    ).normalized()

    fun writeQuickActionsConfig(
        prefs: MutablePreferences,
        config: QuickActionsWidgetConfig,
    ) {
        val normalized = config.normalized()
        prefs[KEY_ACCOUNT_ID] = normalized.accountId
        prefs[KEY_PINNED_ROUTINE_IDS] = encodeRoutineIds(normalized.pinnedRoutineIds)
        prefs[KEY_PINNED_LANDMARKS] = encodeLandmarks(normalized.pinnedLandmarks)
        prefs[KEY_CONFIGURED] = normalized.configured
    }

    fun readEconomyConfig(prefs: Preferences): EconomyWidgetConfig = EconomyWidgetConfig(
        accountId = prefs[KEY_ACCOUNT_ID].orEmpty(),
        accountLabel = prefs[KEY_ACCOUNT_LABEL].orEmpty(),
        privacyRedacted = prefs[KEY_PRIVACY_REDACTED] ?: false,
        configured = prefs[KEY_CONFIGURED] ?: false,
    ).normalized()

    fun writeEconomyConfig(
        prefs: MutablePreferences,
        config: EconomyWidgetConfig,
    ) {
        val normalized = config.normalized()
        prefs[KEY_ACCOUNT_ID] = normalized.accountId
        prefs[KEY_ACCOUNT_LABEL] = normalized.accountLabel
        prefs[KEY_PRIVACY_REDACTED] = normalized.privacyRedacted
        prefs[KEY_CONFIGURED] = normalized.configured
    }

    private fun escape(value: String): String = value
        .replace("\\", "\\\\")
        .replace("|", "\\p")
        .replace("\r", "")
        .replace("\n", "")

    private fun unescape(value: String): String {
        val sb = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '\\' && i + 1 < value.length) {
                when (value[i + 1]) {
                    '\\' -> sb.append('\\')
                    'p' -> sb.append('|')
                    else -> sb.append(value[i + 1])
                }
                i += 2
            } else {
                sb.append(ch)
                i += 1
            }
        }
        return sb.toString()
    }
}
