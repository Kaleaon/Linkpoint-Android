package app.linkpoint.core

import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RadarPresenceEvent
import app.linkpoint.core.model.RadarPresenceTransition
import app.linkpoint.core.model.RadarPresenceZone
import app.linkpoint.core.net.Messages
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * How a resident was most recently encountered during a session.
 */
enum class RecentInteractionSource {
    LOCAL_CHAT,
    IM,
    NEARBY,
    LEFT_REGION,
}

/**
 * A resident recently encountered via local chat, instant message, or radar presence.
 */
data class RecentPerson(
    val id: UUID,
    val name: String?,
    val source: RecentInteractionSource,
    val lastSeenAtMs: Long,
    val lastRegionName: String? = null,
    val lastParcelName: String? = null,
    val firstSeenAtMs: Long = lastSeenAtMs,
    val encounterCount: Int = 1,
)

@Serializable
internal data class PersistedRecentPerson(
    val id: String,
    val name: String? = null,
    val source: String = RecentInteractionSource.NEARBY.name,
    val lastSeenAtMs: Long = 0L,
    val lastRegionName: String? = null,
    val lastParcelName: String? = null,
    val firstSeenAtMs: Long? = null,
    val encounterCount: Int = 1,
)

/**
 * Bounded JSON serializer/deserializer for per-account [RecentPerson] snapshots.
 *
 * Follows the untrusted-storage validation pattern established in `Contacts.kt`:
 * invalid or null UUIDs are dropped, duplicates are collapsed, names are clamped,
 * and output is sorted newest-first and capped at [RecentPeopleTracker.MAX_ENTRIES].
 */
object RecentPeopleCodec {
    const val MAX_NAME_LENGTH = 120
    const val MAX_LOCATION_NAME_LENGTH = 120

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    internal fun cleanLocationName(raw: String?): String? = raw
        ?.replace('\n', ' ')
        ?.replace('\r', ' ')
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.take(MAX_LOCATION_NAME_LENGTH)

    fun encode(entries: Collection<RecentPerson>): String {
        val bounded = entries
            .filter { it.id != Messages.NULL_UUID }
            .sortedWith(RECENT_PERSON_ORDER)
            .take(RecentPeopleTracker.MAX_ENTRIES)
            .map { person ->
                val ts = person.lastSeenAtMs.coerceAtLeast(0L)
                val firstTs = person.firstSeenAtMs.coerceAtLeast(0L).let { if (it == 0L) ts else minOf(it, ts) }
                PersistedRecentPerson(
                    id = person.id.toString(),
                    name = person.name?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_NAME_LENGTH),
                    source = person.source.name,
                    lastSeenAtMs = ts,
                    lastRegionName = cleanLocationName(person.lastRegionName),
                    lastParcelName = cleanLocationName(person.lastParcelName),
                    firstSeenAtMs = firstTs,
                    encounterCount = person.encounterCount.coerceAtLeast(1),
                )
            }
        return json.encodeToString(ListSerializer(PersistedRecentPerson.serializer()), bounded)
    }

    fun decode(text: String?): List<RecentPerson> {
        if (text.isNullOrBlank()) return emptyList()
        val raw = try {
            json.decodeFromString(ListSerializer(PersistedRecentPerson.serializer()), text)
        } catch (_: Exception) {
            return emptyList()
        }
        val byId = LinkedHashMap<UUID, RecentPerson>()
        for (item in raw) {
            val uuid = try {
                UUID.fromString(item.id.trim())
            } catch (_: Exception) {
                continue
            }
            if (uuid == Messages.NULL_UUID) continue
            val source = RecentInteractionSource.entries.firstOrNull { it.name == item.source }
                ?: RecentInteractionSource.NEARBY
            val cleanName = item.name?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_NAME_LENGTH)
            val ts = item.lastSeenAtMs.coerceAtLeast(0L)
            val cleanRegion = cleanLocationName(item.lastRegionName)
            val cleanParcel = cleanLocationName(item.lastParcelName)
            val rawFirst = item.firstSeenAtMs?.coerceAtLeast(0L)
            val firstTs = when {
                rawFirst == null || rawFirst == 0L -> ts
                ts == 0L -> rawFirst
                else -> minOf(rawFirst, ts)
            }
            val count = item.encounterCount.coerceAtLeast(1)
            val existing = byId[uuid]
            if (existing == null || ts > existing.lastSeenAtMs) {
                val mergedFirst = if (existing == null) {
                    firstTs
                } else {
                    minPositive(existing.firstSeenAtMs, firstTs, fallback = ts)
                }
                byId[uuid] = RecentPerson(
                    id = uuid,
                    name = cleanName ?: existing?.name,
                    source = source,
                    lastSeenAtMs = ts,
                    lastRegionName = cleanRegion ?: existing?.lastRegionName,
                    lastParcelName = cleanParcel ?: existing?.lastParcelName,
                    firstSeenAtMs = mergedFirst,
                    encounterCount = maxOf(count, existing?.encounterCount ?: 1),
                )
            } else {
                val mergedName = existing.name ?: cleanName
                val mergedRegion = existing.lastRegionName ?: cleanRegion
                val mergedParcel = existing.lastParcelName ?: cleanParcel
                val mergedFirst = minPositive(existing.firstSeenAtMs, firstTs, fallback = existing.lastSeenAtMs)
                val mergedCount = maxOf(existing.encounterCount, count)
                if (mergedName != existing.name ||
                    mergedRegion != existing.lastRegionName ||
                    mergedParcel != existing.lastParcelName ||
                    mergedFirst != existing.firstSeenAtMs ||
                    mergedCount != existing.encounterCount
                ) {
                    byId[uuid] = existing.copy(
                        name = mergedName,
                        lastRegionName = mergedRegion,
                        lastParcelName = mergedParcel,
                        firstSeenAtMs = mergedFirst,
                        encounterCount = mergedCount,
                    )
                }
            }
        }
        return byId.values
            .sortedWith(RECENT_PERSON_ORDER)
            .take(RecentPeopleTracker.MAX_ENTRIES)
    }

    private fun minPositive(a: Long, b: Long, fallback: Long): Long = when {
        a > 0L && b > 0L -> minOf(a, b)
        a > 0L -> a
        b > 0L -> b
        else -> fallback
    }

    internal val RECENT_PERSON_ORDER: Comparator<RecentPerson> =
        compareByDescending<RecentPerson> { it.lastSeenAtMs }
            .thenBy { it.id.toString() }
}

/**
 * Pure-Kotlin, thread-safe tracker for recently encountered residents.
 *
 * Derives entries exclusively from existing session streams (`chat`, `nearby`,
 * `radarPresenceEvents`, and `knownNames`) with zero additional protocol packets.
 * Bounded to [maxEntries] (default 200), evicting the oldest entries first.
 */
class RecentPeopleTracker(
    private val maxEntries: Int = MAX_ENTRIES,
    private val encounterCooldownMs: Long = ENCOUNTER_COOLDOWN_MS,
    private val locationProvider: () -> Pair<String?, String?> = { null to null },
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
        require(encounterCooldownMs >= 0L) { "encounterCooldownMs must be non-negative" }
    }

    private val lock = Any()
    private val entries = LinkedHashMap<UUID, RecentPerson>()

    /** Returns the current recent residents sorted by most recent timestamp descending. */
    fun snapshot(): List<RecentPerson> = synchronized(lock) {
        snapshotLocked()
    }

    /** Clears all tracked residents and returns an empty snapshot. */
    fun clear(): List<RecentPerson> = synchronized(lock) {
        entries.clear()
        emptyList()
    }

    /**
     * Replaces the tracked set with persisted [persistedEntries], excluding [selfId] and
     * [Messages.NULL_UUID], refreshing names via [knownNameLookup], and enforcing [maxEntries].
     */
    fun hydrate(
        persistedEntries: List<RecentPerson>,
        selfId: UUID? = null,
        knownNameLookup: (UUID) -> String? = { null },
    ): List<RecentPerson> = synchronized(lock) {
        entries.clear()
        for (item in persistedEntries) {
            if (isExcluded(item.id, selfId)) continue
            val resolvedName = cleanName(knownNameLookup(item.id)) ?: cleanName(item.name)
            val existing = entries[item.id]
            val ts = item.lastSeenAtMs.coerceAtLeast(0L)
            val firstTs = item.firstSeenAtMs.coerceAtLeast(0L).let { if (it == 0L) ts else minOf(it, ts) }
            val region = RecentPeopleCodec.cleanLocationName(item.lastRegionName)
            val parcel = RecentPeopleCodec.cleanLocationName(item.lastParcelName)
            val count = item.encounterCount.coerceAtLeast(1)
            if (existing == null || ts >= existing.lastSeenAtMs) {
                entries[item.id] = RecentPerson(
                    id = item.id,
                    name = resolvedName ?: existing?.name,
                    source = item.source,
                    lastSeenAtMs = ts,
                    lastRegionName = region ?: existing?.lastRegionName,
                    lastParcelName = parcel ?: existing?.lastParcelName,
                    firstSeenAtMs = if (existing != null && existing.firstSeenAtMs > 0L) {
                        minOf(existing.firstSeenAtMs, firstTs)
                    } else {
                        firstTs
                    },
                    encounterCount = maxOf(count, existing?.encounterCount ?: 1),
                )
            }
        }
        evictOverflowLocked()
        snapshotLocked()
    }

    /**
     * Records a single resident interaction. Returns the updated snapshot if state changed,
     * or `null` if the resident was excluded or nothing changed.
     */
    fun record(
        id: UUID,
        name: String?,
        source: RecentInteractionSource,
        timestampMs: Long,
        selfId: UUID? = null,
        regionName: String? = null,
        parcelName: String? = null,
    ): List<RecentPerson>? = synchronized(lock) {
        if (!upsertLocked(id, name, source, timestampMs, selfId, regionName, parcelName)) return null
        evictOverflowLocked()
        snapshotLocked()
    }

    /**
     * Records a live [ChatEntry] if it represents a resident local chat or 1-to-1 IM.
     * Excludes historical replays, object chat, system messages, self, and [Messages.NULL_UUID].
     */
    fun recordChatEntry(
        entry: ChatEntry,
        selfId: UUID? = null,
        knownNameLookup: (UUID) -> String? = { null },
        regionName: String? = null,
        parcelName: String? = null,
    ): List<RecentPerson>? {
        if (entry.isHistorical) return null
        val id = entry.fromId ?: return null
        if (isExcluded(id, selfId)) return null
        val source: RecentInteractionSource
        val rawName: String?
        when (entry.kind) {
            ChatKind.LOCAL -> {
                if (entry.outgoing) return null
                source = RecentInteractionSource.LOCAL_CHAT
                rawName = cleanName(knownNameLookup(id)) ?: cleanName(entry.fromName)
            }

            ChatKind.IM -> {
                source = RecentInteractionSource.IM
                rawName = if (entry.outgoing) {
                    cleanName(entry.peerName) ?: cleanName(knownNameLookup(id))
                } else {
                    cleanName(knownNameLookup(id)) ?: cleanName(entry.fromName)
                }
            }

            ChatKind.OBJECT_IM, ChatKind.SYSTEM -> return null
        }
        return record(
            id = id,
            name = rawName,
            source = source,
            timestampMs = entry.timestampMs,
            selfId = selfId,
            regionName = regionName,
            parcelName = parcelName,
        )
    }

    /**
     * Records residents present in a live radar `nearby` snapshot.
     *
     * Routine radar ticks add newly encountered residents as [RecentInteractionSource.NEARBY],
     * transition returning [RecentInteractionSource.LEFT_REGION] residents back to
     * [RecentInteractionSource.NEARBY], and refresh resolved display names without overwriting
     * richer [RecentInteractionSource.LOCAL_CHAT] or [RecentInteractionSource.IM] sources.
     */
    fun recordNearby(
        nearby: List<NearbyAvatar>,
        timestampMs: Long,
        selfId: UUID? = null,
        knownNameLookup: (UUID) -> String? = { null },
        regionName: String? = null,
        parcelName: String? = null,
    ): List<RecentPerson>? = synchronized(lock) {
        if (nearby.isEmpty()) return null
        val (cleanRegion, cleanParcel) = resolveLocation(regionName, parcelName)
        var changed = false
        for (av in nearby) {
            if (isExcluded(av.id, selfId)) continue
            val resolvedName = cleanName(av.name) ?: cleanName(knownNameLookup(av.id))
            val existing = entries[av.id]
            if (existing == null) {
                entries[av.id] = RecentPerson(
                    id = av.id,
                    name = resolvedName,
                    source = RecentInteractionSource.NEARBY,
                    lastSeenAtMs = timestampMs,
                    lastRegionName = cleanRegion,
                    lastParcelName = cleanParcel,
                    firstSeenAtMs = timestampMs,
                    encounterCount = 1,
                )
                changed = true
            } else {
                val nextName = resolvedName ?: existing.name
                val nextSource = if (existing.source == RecentInteractionSource.LEFT_REGION) {
                    RecentInteractionSource.NEARBY
                } else {
                    existing.source
                }
                val isNewEncounter = shouldIncrementEncounter(existing, timestampMs, cleanRegion)
                val shouldBumpTimestamp = existing.source == RecentInteractionSource.LEFT_REGION ||
                    isNewEncounter ||
                    (existing.source == RecentInteractionSource.NEARBY && timestampMs - existing.lastSeenAtMs >= NEARBY_TOUCH_INTERVAL_MS)
                val nextTs = if (shouldBumpTimestamp) maxOf(existing.lastSeenAtMs, timestampMs) else existing.lastSeenAtMs
                val nextRegion = cleanRegion ?: existing.lastRegionName
                val nextParcel = cleanParcel ?: existing.lastParcelName
                val nextCount = if (isNewEncounter) existing.encounterCount + 1 else existing.encounterCount
                if (nextName != existing.name ||
                    nextSource != existing.source ||
                    nextTs != existing.lastSeenAtMs ||
                    nextRegion != existing.lastRegionName ||
                    nextParcel != existing.lastParcelName ||
                    nextCount != existing.encounterCount
                ) {
                    entries[av.id] = existing.copy(
                        name = nextName,
                        source = nextSource,
                        lastSeenAtMs = nextTs,
                        lastRegionName = nextRegion,
                        lastParcelName = nextParcel,
                        encounterCount = nextCount,
                    )
                    changed = true
                }
            }
        }
        if (!changed) return null
        evictOverflowLocked()
        snapshotLocked()
    }

    /**
     * Records region arrival/departure transitions from `radarPresenceEvents`.
     *
     * Region departures transition [RecentInteractionSource.NEARBY] entries to
     * [RecentInteractionSource.LEFT_REGION] and refresh `lastSeenAtMs`, while preserving
     * [RecentInteractionSource.LOCAL_CHAT] / [RecentInteractionSource.IM] as the primary
     * interaction source for residents who also chatted.
     */
    fun recordRadarPresenceEvents(
        events: List<RadarPresenceEvent>,
        selfId: UUID? = null,
        knownNameLookup: (UUID) -> String? = { null },
        regionName: String? = null,
        parcelName: String? = null,
    ): List<RecentPerson>? = synchronized(lock) {
        if (events.isEmpty()) return null
        val (cleanRegion, cleanParcel) = resolveLocation(regionName, parcelName)
        var changed = false
        for (event in events) {
            if (event.zone != RadarPresenceZone.REGION) continue
            val id = event.avatarId
            if (isExcluded(id, selfId)) continue
            val resolvedName = cleanName(event.displayName) ?: cleanName(knownNameLookup(id))
            val existing = entries[id]
            when (event.transition) {
                RadarPresenceTransition.ENTER -> {
                    if (existing == null) {
                        entries[id] = RecentPerson(
                            id = id,
                            name = resolvedName,
                            source = RecentInteractionSource.NEARBY,
                            lastSeenAtMs = event.timestampMs,
                            lastRegionName = cleanRegion,
                            lastParcelName = cleanParcel,
                            firstSeenAtMs = event.timestampMs,
                            encounterCount = 1,
                        )
                        changed = true
                    } else {
                        val nextSource = if (existing.source == RecentInteractionSource.LEFT_REGION) {
                            RecentInteractionSource.NEARBY
                        } else {
                            existing.source
                        }
                        val nextName = resolvedName ?: existing.name
                        val nextTs = maxOf(existing.lastSeenAtMs, event.timestampMs)
                        val nextRegion = cleanRegion ?: existing.lastRegionName
                        val nextParcel = cleanParcel ?: existing.lastParcelName
                        val isNewEncounter = shouldIncrementEncounter(existing, event.timestampMs, cleanRegion)
                        val nextCount = if (isNewEncounter) existing.encounterCount + 1 else existing.encounterCount
                        if (nextName != existing.name ||
                            nextSource != existing.source ||
                            nextTs != existing.lastSeenAtMs ||
                            nextRegion != existing.lastRegionName ||
                            nextParcel != existing.lastParcelName ||
                            nextCount != existing.encounterCount
                        ) {
                            entries[id] = existing.copy(
                                name = nextName,
                                source = nextSource,
                                lastSeenAtMs = nextTs,
                                lastRegionName = nextRegion,
                                lastParcelName = nextParcel,
                                encounterCount = nextCount,
                            )
                            changed = true
                        }
                    }
                }

                RadarPresenceTransition.LEAVE -> {
                    if (existing == null) {
                        entries[id] = RecentPerson(
                            id = id,
                            name = resolvedName,
                            source = RecentInteractionSource.LEFT_REGION,
                            lastSeenAtMs = event.timestampMs,
                            lastRegionName = cleanRegion,
                            lastParcelName = cleanParcel,
                            firstSeenAtMs = event.timestampMs,
                            encounterCount = 1,
                        )
                        changed = true
                    } else {
                        val nextSource = if (existing.source == RecentInteractionSource.NEARBY) {
                            RecentInteractionSource.LEFT_REGION
                        } else {
                            existing.source
                        }
                        val nextName = resolvedName ?: existing.name
                        val nextTs = maxOf(existing.lastSeenAtMs, event.timestampMs)
                        val nextRegion = cleanRegion ?: existing.lastRegionName
                        val nextParcel = cleanParcel ?: existing.lastParcelName
                        if (nextName != existing.name ||
                            nextSource != existing.source ||
                            nextTs != existing.lastSeenAtMs ||
                            nextRegion != existing.lastRegionName ||
                            nextParcel != existing.lastParcelName
                        ) {
                            entries[id] = existing.copy(
                                name = nextName,
                                source = nextSource,
                                lastSeenAtMs = nextTs,
                                lastRegionName = nextRegion,
                                lastParcelName = nextParcel,
                            )
                            changed = true
                        }
                    }
                }
            }
        }
        if (!changed) return null
        evictOverflowLocked()
        snapshotLocked()
    }

    /**
     * Refreshes stored display names for tracked residents when `knownNames` updates.
     * Returns the updated snapshot if at least one name changed, or `null` otherwise.
     */
    fun updateKnownNames(nameUpdates: Map<UUID, String>): List<RecentPerson>? = synchronized(lock) {
        if (entries.isEmpty() || nameUpdates.isEmpty()) return null
        var changed = false
        if (nameUpdates.size <= entries.size) {
            for ((id, rawName) in nameUpdates) {
                val existing = entries[id] ?: continue
                val resolved = cleanName(rawName) ?: continue
                if (existing.name != resolved) {
                    entries[id] = existing.copy(name = resolved)
                    changed = true
                }
            }
        } else {
            for ((id, existing) in entries) {
                val resolved = cleanName(nameUpdates[id]) ?: continue
                if (existing.name != resolved) {
                    entries[id] = existing.copy(name = resolved)
                    changed = true
                }
            }
        }
        if (!changed) return null
        snapshotLocked()
    }

    private fun resolveLocation(regionName: String?, parcelName: String?): Pair<String?, String?> {
        val (fallbackRegion, fallbackParcel) = if (regionName == null && parcelName == null) {
            locationProvider()
        } else {
            null to null
        }
        return RecentPeopleCodec.cleanLocationName(regionName ?: fallbackRegion) to
            RecentPeopleCodec.cleanLocationName(parcelName ?: fallbackParcel)
    }

    private fun shouldIncrementEncounter(
        existing: RecentPerson,
        timestampMs: Long,
        cleanRegion: String?,
    ): Boolean {
        if (timestampMs - existing.lastSeenAtMs >= encounterCooldownMs) return true
        if (cleanRegion != null &&
            existing.lastRegionName != null &&
            !cleanRegion.equals(existing.lastRegionName, ignoreCase = true)
        ) {
            return true
        }
        return false
    }

    private fun upsertLocked(
        id: UUID,
        name: String?,
        source: RecentInteractionSource,
        timestampMs: Long,
        selfId: UUID?,
        regionName: String?,
        parcelName: String?,
    ): Boolean {
        if (isExcluded(id, selfId)) return false
        val clean = cleanName(name)
        val ts = timestampMs.coerceAtLeast(0L)
        val (cleanRegion, cleanParcel) = resolveLocation(regionName, parcelName)
        val existing = entries[id]
        if (existing == null) {
            entries[id] = RecentPerson(
                id = id,
                name = clean,
                source = source,
                lastSeenAtMs = ts,
                lastRegionName = cleanRegion,
                lastParcelName = cleanParcel,
                firstSeenAtMs = ts,
                encounterCount = 1,
            )
            return true
        }
        val nextName = clean ?: existing.name
        val nextTs = maxOf(existing.lastSeenAtMs, ts)
        val nextSource = if (ts >= existing.lastSeenAtMs) source else existing.source
        val nextRegion = cleanRegion ?: existing.lastRegionName
        val nextParcel = cleanParcel ?: existing.lastParcelName
        val nextFirstSeen = if (existing.firstSeenAtMs > 0L && ts > 0L) {
            minOf(existing.firstSeenAtMs, ts)
        } else if (existing.firstSeenAtMs > 0L) {
            existing.firstSeenAtMs
        } else {
            ts
        }
        val isNewEncounter = source != RecentInteractionSource.LEFT_REGION &&
            shouldIncrementEncounter(existing, ts, cleanRegion)
        val nextCount = if (isNewEncounter) existing.encounterCount + 1 else existing.encounterCount
        if (nextName == existing.name &&
            nextTs == existing.lastSeenAtMs &&
            nextSource == existing.source &&
            nextRegion == existing.lastRegionName &&
            nextParcel == existing.lastParcelName &&
            nextFirstSeen == existing.firstSeenAtMs &&
            nextCount == existing.encounterCount
        ) {
            return false
        }
        entries[id] = existing.copy(
            name = nextName,
            source = nextSource,
            lastSeenAtMs = nextTs,
            lastRegionName = nextRegion,
            lastParcelName = nextParcel,
            firstSeenAtMs = nextFirstSeen,
            encounterCount = nextCount,
        )
        return true
    }

    private fun evictOverflowLocked() {
        if (entries.size <= maxEntries) return
        val toDrop = entries.values
            .sortedWith(compareBy<RecentPerson> { it.lastSeenAtMs }.thenBy { it.id.toString() })
            .take(entries.size - maxEntries)
        for (item in toDrop) {
            val _ = entries.remove(item.id)
        }
    }

    private fun snapshotLocked(): List<RecentPerson> = entries.values.sortedWith(RecentPeopleCodec.RECENT_PERSON_ORDER)

    private fun isExcluded(id: UUID, selfId: UUID?): Boolean = id == Messages.NULL_UUID || (selfId != null && id == selfId)

    private fun cleanName(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() }?.take(RecentPeopleCodec.MAX_NAME_LENGTH)

    companion object {
        const val MAX_ENTRIES = 200
        internal const val NEARBY_TOUCH_INTERVAL_MS = 60_000L
        const val ENCOUNTER_COOLDOWN_MS = 30 * 60_000L
    }
}
