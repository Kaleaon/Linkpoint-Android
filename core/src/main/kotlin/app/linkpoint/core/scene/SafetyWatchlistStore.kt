package app.linkpoint.core.scene

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Threat tier for residents tracked in [SafetyWatchlistStore].
 */
enum class SafetyWatchlistTier(
    val wireKey: String,
    val label: String,
    val severityRank: Int,
) {
    WATCH("watch", "Watch", 1),
    HOSTILE("hostile", "Hostile", 2),
    BAN_ON_SIGHT("ban_on_sight", "Ban on Sight", 3),
    ;

    companion object {
        fun byWireKey(key: String?): SafetyWatchlistTier = entries.firstOrNull {
            it.wireKey.equals(key?.trim(), ignoreCase = true) ||
                it.name.equals(key?.trim(), ignoreCase = true)
        } ?: WATCH
    }
}

/**
 * Persistent safety watchlist record for a resident tracked across sessions on an account/grid.
 */
data class SafetyWatchlistEntry(
    val avatarId: UUID,
    val displayName: String,
    val tier: SafetyWatchlistTier = SafetyWatchlistTier.WATCH,
    val anomalyTags: Set<GriefGuardAnomalyKind> = emptySet(),
    val note: String = "",
    val createdAtMs: Long,
    val expiresAtMs: Long? = null,
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean = expiresAtMs != null && expiresAtMs <= nowMs
}

/**
 * Immutable snapshot of [SafetyWatchlistEntry] records with O(1) lookup by avatar UUID.
 */
data class SafetyWatchlistSnapshot(
    val entries: List<SafetyWatchlistEntry> = emptyList(),
) {
    val entriesById: Map<UUID, SafetyWatchlistEntry> = if (entries.isEmpty()) {
        emptyMap()
    } else {
        entries.associateByTo(LinkedHashMap(entries.size)) { it.avatarId }
    }

    val avatarIds: Set<UUID> get() = entriesById.keys
    val isEmpty: Boolean get() = entries.isEmpty()

    operator fun contains(id: UUID): Boolean = id in entriesById

    fun activeEntries(nowMs: Long = System.currentTimeMillis()): List<SafetyWatchlistEntry> = entries.filterNot { it.isExpired(nowMs) }

    fun activeEntriesById(nowMs: Long = System.currentTimeMillis()): Map<UUID, SafetyWatchlistEntry> {
        if (entries.isEmpty()) return emptyMap()
        val out = LinkedHashMap<UUID, SafetyWatchlistEntry>(entries.size)
        for (entry in entries) {
            if (!entry.isExpired(nowMs)) {
                out[entry.avatarId] = entry
            }
        }
        return out
    }

    fun activeEntry(
        id: UUID?,
        nowMs: Long = System.currentTimeMillis(),
    ): SafetyWatchlistEntry? = id?.let { entriesById[it] }?.takeUnless { it.isExpired(nowMs) }

    fun isWatchlisted(
        id: UUID?,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = activeEntry(id, nowMs) != null

    companion object {
        val EMPTY = SafetyWatchlistSnapshot()
    }
}

/**
 * Pure-Kotlin JSON codec for persisting [SafetyWatchlistEntry] records per account and grid.
 */
object SafetyWatchlistCodec {
    const val MAX_ENTRIES = 5_000
    const val MAX_NAME_LENGTH = 160
    const val MAX_NOTE_LENGTH = 512
    private val ZERO_UUID = UUID(0L, 0L)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Serializable
    private data class WireEntry(
        val avatarId: String,
        val displayName: String = "",
        val tier: String = SafetyWatchlistTier.WATCH.wireKey,
        val anomalyTags: List<String> = emptyList(),
        val note: String = "",
        val createdAtMs: Long = 0L,
        val expiresAtMs: Long? = null,
    )

    fun encode(entries: Collection<SafetyWatchlistEntry>): String {
        val wire = entries.take(MAX_ENTRIES).map { entry ->
            WireEntry(
                avatarId = entry.avatarId.toString(),
                displayName = entry.displayName.trim().take(MAX_NAME_LENGTH),
                tier = entry.tier.wireKey,
                anomalyTags = entry.anomalyTags.map { it.name }.sorted(),
                note = entry.note.trim().take(MAX_NOTE_LENGTH),
                createdAtMs = entry.createdAtMs.coerceAtLeast(0L),
                expiresAtMs = entry.expiresAtMs?.takeIf { it > 0L },
            )
        }
        return json.encodeToString(ListSerializer(WireEntry.serializer()), wire)
    }

    fun decode(raw: String?): List<SafetyWatchlistEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        val parsed = try {
            json.decodeFromString(ListSerializer(WireEntry.serializer()), raw)
        } catch (_: Exception) {
            return emptyList()
        }
        val seen = HashSet<UUID>(parsed.size)
        val out = ArrayList<SafetyWatchlistEntry>(parsed.size)
        for (w in parsed) {
            if (out.size >= MAX_ENTRIES) break
            val uuid = try {
                UUID.fromString(w.avatarId.trim())
            } catch (_: Exception) {
                continue
            }
            if (uuid == ZERO_UUID || !seen.add(uuid)) continue
            val tags = buildSet {
                for (rawTag in w.anomalyTags) {
                    val kind = GriefGuardAnomalyKind.entries.firstOrNull {
                        it.name.equals(rawTag.trim(), ignoreCase = true)
                    }
                    if (kind != null) add(kind)
                }
            }
            out += SafetyWatchlistEntry(
                avatarId = uuid,
                displayName = w.displayName.trim().take(MAX_NAME_LENGTH),
                tier = SafetyWatchlistTier.byWireKey(w.tier),
                anomalyTags = tags,
                note = w.note.trim().take(MAX_NOTE_LENGTH),
                createdAtMs = w.createdAtMs.coerceAtLeast(0L),
                expiresAtMs = w.expiresAtMs?.takeIf { it > 0L },
            )
        }
        return out
    }
}

/**
 * Thread-safe store tracking account- and grid-scoped persistent safety watchlist entries,
 * exposing reactive [StateFlow] updates to radar alert routing and moderation UI.
 *
 * Guardrails:
 * - Never allows adding the resident's own avatar (`selfAvatarId`) or `ZERO_UUID`.
 * - Entries are persisted locally per account and grid by the host layer.
 */
class SafetyWatchlistStore(
    initialEntries: List<SafetyWatchlistEntry> = emptyList(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val entries = LinkedHashMap<UUID, SafetyWatchlistEntry>()

    @Volatile
    var version: Long = 0L
        private set

    private val _state: MutableStateFlow<SafetyWatchlistSnapshot>
    val state: StateFlow<SafetyWatchlistSnapshot>

    init {
        val nowMs = clock()
        for (entry in initialEntries) {
            if (isValidTarget(entry.avatarId, null) && !entry.isExpired(nowMs)) {
                entries[entry.avatarId] = entry
            }
        }
        _state = MutableStateFlow(buildSnapshotLocked())
        state = _state.asStateFlow()
    }

    /**
     * Inserts or updates a watchlist entry, merging existing [SafetyWatchlistEntry.anomalyTags]
     * when [mergeTags] is true. Returns `false` if rejected (`selfAvatarId` or `ZERO_UUID`).
     */
    fun upsert(
        entry: SafetyWatchlistEntry,
        selfAvatarId: UUID? = null,
        mergeTags: Boolean = true,
        preserveHigherTier: Boolean = false,
    ): Boolean {
        if (!isValidTarget(entry.avatarId, selfAvatarId)) return false
        synchronized(lock) {
            val existing = entries[entry.avatarId]
            val mergedTier = if (preserveHigherTier && existing != null && existing.tier.severityRank > entry.tier.severityRank) {
                existing.tier
            } else {
                entry.tier
            }
            val mergedTags = if (mergeTags && existing != null) {
                existing.anomalyTags + entry.anomalyTags
            } else {
                entry.anomalyTags
            }
            val resolvedName = entry.displayName.trim().ifBlank { existing?.displayName.orEmpty() }
                .take(SafetyWatchlistCodec.MAX_NAME_LENGTH)
            val resolvedNote = entry.note.trim().ifBlank { existing?.note.orEmpty() }
                .take(SafetyWatchlistCodec.MAX_NOTE_LENGTH)
            entries[entry.avatarId] = entry.copy(
                displayName = resolvedName,
                tier = mergedTier,
                anomalyTags = mergedTags,
                note = resolvedNote,
            )
            publishLocked()
            return true
        }
    }

    /**
     * Promotes a [GriefGuardIncident] offender into the persistent safety watchlist in one step.
     * Returns the created/updated [SafetyWatchlistEntry], or `null` if no valid offender UUID exists
     * or the target is `selfAvatarId`.
     */
    fun promoteFromIncident(
        incident: GriefGuardIncident,
        tier: SafetyWatchlistTier = defaultTierForAnomaly(incident.reason),
        note: String = "",
        expiresAtMs: Long? = null,
        selfAvatarId: UUID? = null,
        nowMs: Long = clock(),
    ): SafetyWatchlistEntry? {
        val offenderId = GriefGuardCoordinator.resolveWatchlistOffenderId(incident) ?: return null
        if (!isValidTarget(offenderId, selfAvatarId)) return null
        val displayName = incident.offenderName?.trim()?.takeIf { it.isNotEmpty() }
            ?: incident.objectName?.trim()?.takeIf { it.isNotEmpty() }
            ?: offenderId.toString().take(8)
        val entry = SafetyWatchlistEntry(
            avatarId = offenderId,
            displayName = displayName,
            tier = tier,
            anomalyTags = setOf(incident.reason),
            note = note.trim(),
            createdAtMs = nowMs,
            expiresAtMs = expiresAtMs,
        )
        if (!upsert(entry, selfAvatarId = selfAvatarId, mergeTags = true, preserveHigherTier = true)) {
            return null
        }
        return _state.value.entriesById[offenderId]
    }

    /** Removes [avatarId] from the persistent safety watchlist. */
    fun remove(avatarId: UUID): Boolean = synchronized(lock) {
        if (entries.remove(avatarId) != null) {
            publishLocked()
            true
        } else {
            false
        }
    }

    /** Replaces all entries (e.g. after switching accounts or grids), pruning expired or self entries. */
    fun load(
        newEntries: List<SafetyWatchlistEntry>,
        selfAvatarId: UUID? = null,
        nowMs: Long = clock(),
    ) {
        synchronized(lock) {
            entries.clear()
            for (entry in newEntries) {
                if (isValidTarget(entry.avatarId, selfAvatarId) && !entry.isExpired(nowMs)) {
                    entries[entry.avatarId] = entry
                }
            }
            publishLocked()
        }
    }

    /** Removes any entries whose [SafetyWatchlistEntry.expiresAtMs] has elapsed at [nowMs]. */
    fun pruneExpired(nowMs: Long = clock()): Int = synchronized(lock) {
        var removed = 0
        val iter = entries.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().value.isExpired(nowMs)) {
                iter.remove()
                removed++
            }
        }
        if (removed > 0) {
            publishLocked()
        }
        removed
    }

    /** Clears all watchlist entries in memory. */
    fun clearAll(): Boolean = synchronized(lock) {
        if (entries.isEmpty()) return false
        entries.clear()
        publishLocked()
        true
    }

    fun activeEntry(
        id: UUID?,
        nowMs: Long = clock(),
    ): SafetyWatchlistEntry? = _state.value.activeEntry(id, nowMs)

    fun isWatchlisted(
        id: UUID?,
        nowMs: Long = clock(),
    ): Boolean = _state.value.isWatchlisted(id, nowMs)

    private fun buildSnapshotLocked(): SafetyWatchlistSnapshot = SafetyWatchlistSnapshot(
        entries = entries.values.sortedWith(
            compareByDescending<SafetyWatchlistEntry> { it.tier.severityRank }
                .thenByDescending { it.createdAtMs },
        ),
    )

    private fun publishLocked() {
        version++
        _state.value = buildSnapshotLocked()
    }

    companion object {
        val ZERO_UUID: UUID = UUID(0L, 0L)

        fun isValidTarget(
            id: UUID?,
            selfAvatarId: UUID? = null,
        ): Boolean = id != null && id != ZERO_UUID && (selfAvatarId == null || id != selfAvatarId)

        fun defaultTierForAnomaly(kind: GriefGuardAnomalyKind): SafetyWatchlistTier = when (kind) {
            GriefGuardAnomalyKind.AVATAR_CRASHER_ARC,
            GriefGuardAnomalyKind.VISUAL_STROBE,
            -> SafetyWatchlistTier.BAN_ON_SIGHT

            GriefGuardAnomalyKind.PARTICLE_FLOOD,
            GriefGuardAnomalyKind.SOUND_SPAM,
            GriefGuardAnomalyKind.AVATAR_ATTACHMENT_BURST,
            -> SafetyWatchlistTier.HOSTILE

            GriefGuardAnomalyKind.CHAT_FLOOD,
            GriefGuardAnomalyKind.IM_FLOOD,
            GriefGuardAnomalyKind.SCRIPT_DIALOG_FLOOD,
            GriefGuardAnomalyKind.OFFER_FLOOD,
            GriefGuardAnomalyKind.TELEPORT_LURE_FLOOD,
            GriefGuardAnomalyKind.NEWLINE_FLOOD,
            -> SafetyWatchlistTier.WATCH
        }
    }
}
