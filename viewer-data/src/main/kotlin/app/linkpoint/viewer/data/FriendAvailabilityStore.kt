package app.linkpoint.viewer.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.tools.FriendAvailabilityHeatmap
import app.linkpoint.core.tools.FriendPresenceProfile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * Strictly local, app-private [SharedPreferences] store for per-grid friend availability profiles.
 *
 * All presence buckets stay on the user's device, scoped by canonicalized grid key so Second Life
 * and OpenSim friend UUIDs never mix, and can be cleared immediately on demand.
 */
class FriendAvailabilityStore(
    private val context: Context,
) {
    private val lock = Any()
    private val sp: SharedPreferences
        get() = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Loads all persisted [FriendPresenceProfile] records for [gridScope]. */
    fun loadForGrid(gridScope: String): Map<UUID, FriendPresenceProfile> {
        val key = storageKey(gridScope)
        return synchronized(lock) {
            decodeGridMap(sp.getString(key, null))
        }
    }

    /**
     * Records online observations for [friendIds] at [timestampMs] under [gridScope], persisting
     * updated rolling UTC buckets and last-seen timestamps.
     */
    fun recordOnlineTransitions(
        gridScope: String,
        friendIds: Collection<UUID>,
        timestampMs: Long = System.currentTimeMillis(),
    ): Map<UUID, FriendPresenceProfile> {
        if (friendIds.isEmpty()) return loadForGrid(gridScope)
        val key = storageKey(gridScope)
        return synchronized(lock) {
            val current = decodeGridMap(sp.getString(key, null)).toMutableMap()
            var changed = false
            for (friendId in friendIds) {
                val updated = FriendAvailabilityHeatmap.recordOnlineObservation(
                    existing = current[friendId],
                    friendId = friendId,
                    timestampMs = timestampMs,
                )
                if (current[friendId] != updated) {
                    current[friendId] = updated
                    changed = true
                }
            }
            if (changed) {
                sp.edit {
                    putString(key, encodeGridMap(current))
                }
            }
            current
        }
    }

    /** Clears stored presence history for a single [gridScope]. */
    fun clearGrid(gridScope: String) {
        val key = storageKey(gridScope)
        synchronized(lock) {
            sp.edit { remove(key) }
        }
    }

    /** Clears all stored presence history across every grid immediately. */
    fun clearAll() {
        synchronized(lock) {
            sp.edit { clear() }
        }
    }

    private fun storageKey(gridScope: String): String {
        val normalized = gridScope.trim().takeIf { it.isNotEmpty() }?.let(GridCacheKey::sanitize)
            ?: GridCacheKey.DEFAULT
        return "$KEY_GRID_PREFIX$normalized"
    }

    companion object {
        const val PREFS_NAME = "linkpoint_friend_availability_v1"
        private const val KEY_GRID_PREFIX = "grid_profiles_"

        private val json = Json {
            ignoreUnknownKeys = true
        }

        internal fun encodeGridMap(profiles: Map<UUID, FriendPresenceProfile>): String {
            val root = buildJsonObject {
                for ((uuid, profile) in profiles) {
                    put(
                        uuid.toString(),
                        buildJsonObject {
                            put("lastSeenUtcMs", profile.lastSeenUtcMs)
                            put("sessionCount", profile.sessionCount)
                            put("lastDecayUtcMs", profile.lastDecayUtcMs)
                            put(
                                "buckets",
                                buildJsonArray {
                                    for (v in profile.utcBuckets) {
                                        add(v)
                                    }
                                },
                            )
                        },
                    )
                }
            }
            return root.toString()
        }

        internal fun decodeGridMap(raw: String?): Map<UUID, FriendPresenceProfile> {
            if (raw.isNullOrBlank()) return emptyMap()
            return runCatching {
                val root = json.parseToJsonElement(raw).jsonObject
                val result = LinkedHashMap<UUID, FriendPresenceProfile>(root.size)
                for ((idStr, elem) in root) {
                    val uuid = runCatching { UUID.fromString(idStr) }.getOrNull() ?: continue
                    val obj = elem as? JsonObject ?: continue
                    val lastSeen = (obj["lastSeenUtcMs"] as? JsonPrimitive)?.longOrNull ?: continue
                    val sessionCount = ((obj["sessionCount"] as? JsonPrimitive)?.intOrNull ?: 0).coerceAtLeast(0)
                    val lastDecay = (obj["lastDecayUtcMs"] as? JsonPrimitive)?.longOrNull ?: lastSeen
                    val arr = obj["buckets"] as? JsonArray ?: continue
                    if (arr.size != FriendAvailabilityHeatmap.BUCKET_COUNT) continue
                    val buckets = FloatArray(FriendAvailabilityHeatmap.BUCKET_COUNT) { idx ->
                        ((arr[idx] as? JsonPrimitive)?.floatOrNull ?: 0f).coerceAtLeast(0f)
                    }
                    result[uuid] = FriendPresenceProfile(
                        friendId = uuid,
                        utcBuckets = buckets,
                        lastSeenUtcMs = lastSeen,
                        sessionCount = sessionCount,
                        lastDecayUtcMs = lastDecay,
                    )
                }
                result
            }.getOrElse { emptyMap() }
        }
    }
}
