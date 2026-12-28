package app.linkpoint.core.tools

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.RadarPresenceEvent
import app.linkpoint.core.model.RadarPresenceTransition
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale
import java.util.UUID

/**
 * A named Firestorm-style Contact Set grouping friends with a shared tint color,
 * presence alert policy, and sort preference.
 */
@Serializable
data class ContactSet(
    val id: String,
    val name: String,
    /** Opaque 32-bit ARGB color (`0xFFRRGGBB`). */
    val colorArgb: Long = ContactSets.DEFAULT_COLOR_ARGB,
    /** Whether online/offline presence alerts are enabled for members of this set. */
    val notifyPresence: Boolean = true,
    /** Whether friends in this set are sorted online-first before alphabetical order. */
    val sortByOnline: Boolean = true,
    /** Canonical lowercase UUID strings of residents in this set. */
    val memberIds: List<String> = emptyList(),
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

/**
 * Per-account Contact Sets store state, completely independent from off-grid [Contact] records.
 */
@Serializable
data class ContactSetState(
    val schemaVersion: Int = ContactSets.SCHEMA_VERSION,
    val sets: List<ContactSet> = emptyList(),
    /** Map from canonical lowercase resident UUID string to trimmed private alias. */
    val aliases: Map<String, String> = emptyMap(),
    /** Disjoint groups of linked alternate accounts. */
    val altGroups: List<AltIdentityGroup> = emptyList(),
    /** Map from canonical lowercase resident UUID string to bounded trimmed private note. */
    val notes: Map<String, String> = emptyMap(),
) {
    val isEmpty: Boolean
        get() = sets.isEmpty() && aliases.isEmpty() && altGroups.isEmpty() && notes.isEmpty()

    companion object {
        val EMPTY = ContactSetState()
    }
}

/**
 * Cross-surface resolved Contact Set attributes for a single resident.
 *
 * Resolution rules:
 * - **Color**: First matching set in [ContactSetState.sets] order provides [colorArgb].
 *   When `isBlocked` is `true`, [colorArgb] is always `null` so blocked/muted error styling
 *   is never overridden.
 * - **Presence alerts**: `true` when the resident belongs to no sets (preserving default alerts);
 *   otherwise `true` if any matching set has [ContactSet.notifyPresence] enabled, and `false`
 *   only when all matching sets disable presence alerts.
 * - **Alias**: Trimmed per-resident private alias, or `null` if unset.
 */
data class ResolvedContactSetInfo(
    val sets: List<ContactSet> = emptyList(),
    val primarySet: ContactSet? = null,
    val colorArgb: Long? = null,
    val alias: String? = null,
    val shouldNotifyPresence: Boolean = true,
    val altGroup: AltIdentityGroup? = null,
    val linkedAlts: List<UUID> = emptyList(),
    val primaryAltId: UUID? = null,
    val privateNote: String? = null,
    val ownPrivateNote: String? = null,
) {
    val hasAlias: Boolean
        get() = !alias.isNullOrBlank()

    val hasLinkedAlts: Boolean
        get() = linkedAlts.isNotEmpty()

    val hasPrivateNote: Boolean
        get() = !privateNote.isNullOrBlank()

    val isSharedPrivateNote: Boolean
        get() = hasPrivateNote && ownPrivateNote.isNullOrBlank()

    fun isAltOfPrimary(residentId: UUID?): Boolean = primaryAltId != null && residentId != null && primaryAltId != residentId

    fun displayName(
        originalName: String?,
        fallback: String = "—",
    ): String = alias?.takeIf { it.isNotBlank() }
        ?: originalName?.trim()?.takeIf { it.isNotEmpty() }
        ?: fallback

    companion object {
        val EMPTY = ResolvedContactSetInfo()
    }
}

/**
 * Defensive codec, pure state reducer, and deterministic cross-surface resolver for Contact Sets.
 */
object ContactSets {
    const val SCHEMA_VERSION = 2
    const val MAX_SETS = 64
    const val MAX_SET_NAME_LENGTH = 48
    const val MAX_MEMBERS_PER_SET = 500
    const val MAX_ALIASES = 2000
    const val MAX_ALIAS_LENGTH = 64
    const val MAX_ALT_GROUPS = ContactSetIdentityReducer.MAX_ALT_GROUPS
    const val MAX_MEMBERS_PER_ALT_GROUP = ContactSetIdentityReducer.MAX_MEMBERS_PER_ALT_GROUP
    const val MAX_ALT_GROUP_LABEL_LENGTH = ContactSetIdentityReducer.MAX_ALT_GROUP_LABEL_LENGTH
    const val MAX_NOTES = ContactSetIdentityReducer.MAX_NOTES
    const val MAX_NOTE_LENGTH = ContactSetIdentityReducer.MAX_NOTE_LENGTH
    const val MAX_BATCH_TELEPORT_RECIPIENTS = 20
    const val BATCH_TELEPORT_INTERVAL_MS = 350L

    const val DEFAULT_COLOR_ARGB: Long = 0xFF2E7D32L

    /** Curated high-contrast swatch palette for Contact Sets. */
    val PALETTE_COLORS: List<Long> = listOf(
        0xFF2E7D32L, // Forest Green
        0xFF1565C0L, // Cobalt Blue
        0xFF6A1B9AL, // Royal Purple
        0xFFC62828L, // Crimson Red
        0xFFEF6C00L, // Amber Orange
        0xFF00838FL, // Deep Teal
        0xFFAD1457L, // Berry Magenta
        0xFF4E342EL, // Espresso Brown
        0xFF283593L, // Indigo
        0xFF558B2FL, // Olive Green
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * Sanitizes a stored or user-supplied ARGB color to an opaque 32-bit `0xFFRRGGBB` value.
     * Zero or negative sentinel values fall back to [DEFAULT_COLOR_ARGB].
     */
    fun sanitizeColorArgb(raw: Long): Long {
        if (raw <= 0L) return DEFAULT_COLOR_ARGB
        val rgb = raw and 0x00FFFFFFL
        return 0xFF000000L or rgb
    }

    fun normalizeUuid(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val parsed = runCatching { UUID.fromString(trimmed) }.getOrNull() ?: return null
        if (parsed == Messages.NULL_UUID) return null
        return parsed.toString().lowercase(Locale.US)
    }

    fun normalizeUuid(id: UUID?): String? {
        if (id == null || id == Messages.NULL_UUID) return null
        return id.toString().lowercase(Locale.US)
    }

    fun sanitizeSetName(raw: String?): String = raw.orEmpty()
        .replace('\n', ' ')
        .replace('\r', ' ')
        .trim()
        .take(MAX_SET_NAME_LENGTH)

    fun sanitizeAlias(raw: String?): String = raw.orEmpty()
        .replace('\n', ' ')
        .replace('\r', ' ')
        .trim()
        .take(MAX_ALIAS_LENGTH)

    fun sanitizeAltGroupLabel(raw: String?): String = ContactSetIdentityReducer.sanitizeLabel(raw)

    fun sanitizeNote(raw: String?): String = ContactSetIdentityReducer.sanitizeNote(raw)

    fun encode(state: ContactSetState): String = json.encodeToString(ContactSetState.serializer(), state)

    /**
     * Stored JSON is untrusted: corrupt payloads return [ContactSetState.EMPTY],
     * invalid UUIDs/blank names/duplicate set IDs are dropped, and all counts/lengths/colors are clamped.
     */
    fun decode(
        text: String?,
        now: Long = System.currentTimeMillis(),
    ): ContactSetState {
        if (text.isNullOrBlank()) return ContactSetState.EMPTY
        val raw = try {
            json.decodeFromString(ContactSetState.serializer(), text)
        } catch (_: Exception) {
            return ContactSetState.EMPTY
        }
        val seenSetIds = HashSet<String>()
        val sanitizedSets = raw.sets.mapNotNull { set ->
            val cleanId = set.id.trim().take(64)
            val cleanName = sanitizeSetName(set.name)
            if (cleanId.isEmpty() || cleanName.isEmpty() || !seenSetIds.add(cleanId)) {
                return@mapNotNull null
            }
            val cleanMembers = LinkedHashSet<String>()
            for (member in set.memberIds) {
                if (cleanMembers.size >= MAX_MEMBERS_PER_SET) break
                val normalized = normalizeUuid(member) ?: continue
                cleanMembers.add(normalized)
            }
            ContactSet(
                id = cleanId,
                name = cleanName,
                colorArgb = sanitizeColorArgb(set.colorArgb),
                notifyPresence = set.notifyPresence,
                sortByOnline = set.sortByOnline,
                memberIds = cleanMembers.toList(),
                createdAt = if (set.createdAt > 0L) set.createdAt else now,
                updatedAt = if (set.updatedAt > 0L) set.updatedAt else now,
            )
        }.take(MAX_SETS)

        val sanitizedAliases = LinkedHashMap<String, String>()
        for ((rawId, rawAlias) in raw.aliases) {
            if (sanitizedAliases.size >= MAX_ALIASES) break
            val normalizedId = normalizeUuid(rawId) ?: continue
            val cleanAlias = sanitizeAlias(rawAlias)
            if (cleanAlias.isEmpty()) continue
            sanitizedAliases[normalizedId] = cleanAlias
        }

        return ContactSetState(
            schemaVersion = SCHEMA_VERSION,
            sets = sanitizedSets,
            aliases = sanitizedAliases,
            altGroups = ContactSetIdentityReducer.sanitizeAltGroups(raw.altGroups, now),
            notes = ContactSetIdentityReducer.sanitizeNotes(raw.notes),
        )
    }

    fun setsFor(
        state: ContactSetState,
        residentId: UUID?,
    ): List<ContactSet> {
        val key = normalizeUuid(residentId) ?: return emptyList()
        return state.sets.filter { key in it.memberIds }
    }

    fun aliasFor(
        state: ContactSetState,
        residentId: UUID?,
    ): String? {
        val key = normalizeUuid(residentId) ?: return null
        return state.aliases[key]?.takeIf { it.isNotBlank() }
    }

    fun altGroupFor(
        state: ContactSetState,
        residentId: UUID?,
    ): AltIdentityGroup? = ContactSetIdentityReducer.altGroupFor(state, residentId)

    fun linkedAltsFor(
        state: ContactSetState,
        residentId: UUID?,
    ): List<UUID> = ContactSetIdentityReducer.linkedAltsFor(state, residentId)

    fun noteFor(
        state: ContactSetState,
        residentId: UUID?,
    ): String? = ContactSetIdentityReducer.ownNoteFor(state, residentId)

    fun resolvedNoteFor(
        state: ContactSetState,
        residentId: UUID?,
    ): String? = ContactSetIdentityReducer.resolvedNoteFor(state, residentId)

    fun presenceNotificationOverride(
        state: ContactSetState,
        residentId: UUID?,
    ): Boolean? {
        val matching = setsFor(state, residentId)
        if (matching.isEmpty()) return null
        return matching.any { it.notifyPresence }
    }

    fun shouldNotifyPresence(
        state: ContactSetState,
        residentId: UUID?,
    ): Boolean = presenceNotificationOverride(state, residentId) ?: true

    fun resolve(
        state: ContactSetState,
        residentId: UUID?,
        isBlocked: Boolean = false,
    ): ResolvedContactSetInfo {
        if (residentId == null || residentId == Messages.NULL_UUID) {
            return ResolvedContactSetInfo.EMPTY
        }
        val matching = setsFor(state, residentId)
        val primary = matching.firstOrNull()
        val alias = aliasFor(state, residentId)
        val shouldNotify = if (matching.isEmpty()) true else matching.any { it.notifyPresence }
        val altGroup = altGroupFor(state, residentId)
        val linkedAlts = linkedAltsFor(state, residentId)
        val primaryAltId = altGroup?.primaryResidentId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        val ownNote = noteFor(state, residentId)
        val resolvedNote = ownNote ?: resolvedNoteFor(state, residentId)
        return ResolvedContactSetInfo(
            sets = matching,
            primarySet = primary,
            colorArgb = if (isBlocked) null else primary?.colorArgb,
            alias = alias,
            shouldNotifyPresence = shouldNotify,
            altGroup = altGroup,
            linkedAlts = linkedAlts,
            primaryAltId = primaryAltId,
            privateNote = resolvedNote,
            ownPrivateNote = ownNote,
        )
    }

    fun createSet(
        state: ContactSetState,
        name: String,
        colorArgb: Long = DEFAULT_COLOR_ARGB,
        notifyPresence: Boolean = true,
        sortByOnline: Boolean = true,
        memberIds: Collection<UUID> = emptyList(),
        id: String = UUID.randomUUID().toString(),
        now: Long = System.currentTimeMillis(),
    ): ContactSetState {
        val cleanName = sanitizeSetName(name)
        val cleanId = id.trim().take(64)
        if (cleanName.isEmpty() || cleanId.isEmpty() || state.sets.size >= MAX_SETS) return state
        if (state.sets.any { it.id == cleanId }) return state
        val normalizedMembers = memberIds.mapNotNull { normalizeUuid(it) }.distinct().take(MAX_MEMBERS_PER_SET)
        val newSet = ContactSet(
            id = cleanId,
            name = cleanName,
            colorArgb = sanitizeColorArgb(colorArgb),
            notifyPresence = notifyPresence,
            sortByOnline = sortByOnline,
            memberIds = normalizedMembers,
            createdAt = now,
            updatedAt = now,
        )
        return state.copy(sets = state.sets + newSet)
    }

    fun updateSet(
        state: ContactSetState,
        setId: String,
        name: String,
        colorArgb: Long,
        notifyPresence: Boolean,
        sortByOnline: Boolean,
        now: Long = System.currentTimeMillis(),
    ): ContactSetState {
        val cleanName = sanitizeSetName(name)
        if (cleanName.isEmpty()) return state
        val idx = state.sets.indexOfFirst { it.id == setId }
        if (idx < 0) return state
        val current = state.sets[idx]
        val updated = current.copy(
            name = cleanName,
            colorArgb = sanitizeColorArgb(colorArgb),
            notifyPresence = notifyPresence,
            sortByOnline = sortByOnline,
            updatedAt = now,
        )
        val nextSets = state.sets.toMutableList().apply { this[idx] = updated }
        return state.copy(sets = nextSets)
    }

    fun deleteSet(
        state: ContactSetState,
        setId: String,
    ): ContactSetState {
        val nextSets = state.sets.filterNot { it.id == setId }
        if (nextSets.size == state.sets.size) return state
        return state.copy(sets = nextSets)
    }

    fun setMembership(
        state: ContactSetState,
        setId: String,
        residentId: UUID,
        isMember: Boolean,
        now: Long = System.currentTimeMillis(),
    ): ContactSetState {
        val key = normalizeUuid(residentId) ?: return state
        val idx = state.sets.indexOfFirst { it.id == setId }
        if (idx < 0) return state
        val current = state.sets[idx]
        val nextMembers = if (isMember) {
            if (key in current.memberIds || current.memberIds.size >= MAX_MEMBERS_PER_SET) {
                return state
            }
            current.memberIds + key
        } else {
            if (key !in current.memberIds) return state
            current.memberIds.filterNot { it == key }
        }
        val nextSets = state.sets.toMutableList().apply {
            this[idx] = current.copy(memberIds = nextMembers, updatedAt = now)
        }
        return state.copy(sets = nextSets)
    }

    fun setMembers(
        state: ContactSetState,
        setId: String,
        memberIds: Collection<UUID>,
        now: Long = System.currentTimeMillis(),
    ): ContactSetState {
        val idx = state.sets.indexOfFirst { it.id == setId }
        if (idx < 0) return state
        val normalized = memberIds.mapNotNull { normalizeUuid(it) }.distinct().take(MAX_MEMBERS_PER_SET)
        val current = state.sets[idx]
        val nextSets = state.sets.toMutableList().apply {
            this[idx] = current.copy(memberIds = normalized, updatedAt = now)
        }
        return state.copy(sets = nextSets)
    }

    fun setAlias(
        state: ContactSetState,
        residentId: UUID,
        alias: String?,
    ): ContactSetState {
        val key = normalizeUuid(residentId) ?: return state
        val clean = sanitizeAlias(alias)
        if (clean.isEmpty()) {
            if (key !in state.aliases) return state
            val next = LinkedHashMap(state.aliases).apply { remove(key) }
            return state.copy(aliases = next)
        }
        if (key !in state.aliases && state.aliases.size >= MAX_ALIASES) return state
        if (state.aliases[key] == clean) return state
        val next = LinkedHashMap(state.aliases).apply { put(key, clean) }
        return state.copy(aliases = next)
    }

    fun linkAlt(
        state: ContactSetState,
        residentId: UUID,
        altId: UUID,
        label: String? = null,
        id: String = UUID.randomUUID().toString(),
        now: Long = System.currentTimeMillis(),
    ): ContactSetState = ContactSetIdentityReducer.linkAlt(
        state = state,
        residentId = residentId,
        altId = altId,
        label = label,
        id = id,
        now = now,
    )

    fun unlinkAlt(
        state: ContactSetState,
        residentId: UUID,
        now: Long = System.currentTimeMillis(),
    ): ContactSetState = ContactSetIdentityReducer.unlinkAlt(
        state = state,
        residentId = residentId,
        now = now,
    )

    fun restoreAltGroup(
        state: ContactSetState,
        priorGroup: AltIdentityGroup,
        unlinkedResidentId: UUID,
        now: Long = System.currentTimeMillis(),
    ): ContactSetState = ContactSetIdentityReducer.restoreAltGroup(
        state = state,
        priorGroup = priorGroup,
        unlinkedResidentId = unlinkedResidentId,
        now = now,
    )

    fun setAltGroupPrimary(
        state: ContactSetState,
        groupId: String,
        primaryResidentId: UUID,
        now: Long = System.currentTimeMillis(),
    ): ContactSetState = ContactSetIdentityReducer.setAltGroupPrimary(
        state = state,
        groupId = groupId,
        primaryResidentId = primaryResidentId,
        now = now,
    )

    fun setAltGroupLabel(
        state: ContactSetState,
        groupId: String,
        label: String?,
        now: Long = System.currentTimeMillis(),
    ): ContactSetState = ContactSetIdentityReducer.setAltGroupLabel(
        state = state,
        groupId = groupId,
        label = label,
        now = now,
    )

    fun setNote(
        state: ContactSetState,
        residentId: UUID,
        note: String?,
    ): ContactSetState = ContactSetIdentityReducer.setNote(
        state = state,
        residentId = residentId,
        note = note,
    )

    /**
     * Returns online friends belonging to [set], excluding [selfId] and [Messages.NULL_UUID],
     * capped at [maxCount] for safe batch conference or teleport actions.
     */
    fun onlineBatchRecipients(
        set: ContactSet,
        friends: Collection<Friend>,
        selfId: UUID?,
        maxCount: Int = MAX_BATCH_TELEPORT_RECIPIENTS,
    ): List<Friend> {
        val memberKeys = set.memberIds.toHashSet()
        return friends
            .asSequence()
            .filter { f ->
                f.online == true &&
                    f.id != Messages.NULL_UUID &&
                    f.id != selfId &&
                    normalizeUuid(f.id) in memberKeys
            }
            .distinctBy { it.id }
            .take(maxCount.coerceAtLeast(0))
            .toList()
    }

    /**
     * Returns offline friends belonging to [set], excluding [selfId] and [Messages.NULL_UUID],
     * capped at [maxCount] for optional opt-in SLURL IM fallback.
     */
    fun offlineBatchRecipients(
        set: ContactSet,
        friends: Collection<Friend>,
        selfId: UUID?,
        maxCount: Int = MAX_BATCH_TELEPORT_RECIPIENTS,
    ): List<Friend> {
        val memberKeys = set.memberIds.toHashSet()
        return friends
            .asSequence()
            .filter { f ->
                f.online != true &&
                    f.id != Messages.NULL_UUID &&
                    f.id != selfId &&
                    normalizeUuid(f.id) in memberKeys
            }
            .distinctBy { it.id }
            .take(maxCount.coerceAtLeast(0))
            .toList()
    }

    /**
     * Partitions ad-hoc multi-selected friend IDs into `(online, offline)` lists excluding
     * [selfId] and [Messages.NULL_UUID], preserving the shared [maxCount] recipient budget
     * (online recipients first, offline recipients filling any remaining slots up to [maxCount]).
     */
    fun partitionAdHocBatchRecipients(
        selectedIds: Collection<UUID>,
        friends: Collection<Friend>,
        selfId: UUID?,
        maxCount: Int = MAX_BATCH_TELEPORT_RECIPIENTS,
    ): Pair<List<Friend>, List<Friend>> {
        val idSet = selectedIds.toHashSet()
        val eligible = friends
            .asSequence()
            .filter { f ->
                f.id in idSet &&
                    f.id != Messages.NULL_UUID &&
                    f.id != selfId
            }
            .distinctBy { it.id }
            .toList()
        val cap = maxCount.coerceAtLeast(0)
        val online = eligible.filter { it.online == true }.take(cap)
        val remaining = (cap - online.size).coerceAtLeast(0)
        val offline = eligible.filter { it.online != true }.take(remaining)
        return online to offline
    }
}

/**
 * Structured event emitted when another resident responds to an outgoing teleport lure
 * via `ImDialog.ACCEPT_LURE` (23) or `ImDialog.DENY_LURE` (24).
 */
data class LureReplyEvent(
    val fromAgentId: UUID,
    val fromName: String?,
    val accepted: Boolean,
    val message: String?,
    val sessionId: UUID,
    val timestampMs: Long,
)

/** Per-invitee lifecycle status inside an active batch teleport rally. */
enum class TeleportRallyMemberStatus {
    QUEUED,
    INVITED,
    ACCEPTED,
    ARRIVED,
    DECLINED,
    OFFLINE_SLURL_SENT,
}

/** State of an individual friend participating in a teleport rally. */
data class TeleportRallyMember(
    val agentId: UUID,
    val displayName: String,
    val isOnlineTarget: Boolean,
    val status: TeleportRallyMemberStatus,
    val updatedAtMs: Long,
    val replyMessage: String? = null,
)

/**
 * Session-scoped live state for an active batch teleport rally.
 */
data class TeleportRallyState(
    val id: UUID,
    val title: String,
    val hostRegionName: String,
    val hostSlurl: String,
    val inviteMessage: String,
    val startedAtMs: Long,
    val lastActivityMs: Long,
    val members: List<TeleportRallyMember>,
) {
    val onlineMembers: List<TeleportRallyMember>
        get() = members.filter { it.isOnlineTarget }

    val offlineMembers: List<TeleportRallyMember>
        get() = members.filterNot { it.isOnlineTarget }

    val onlineTotalCount: Int
        get() = onlineMembers.size

    val arrivedCount: Int
        get() = onlineMembers.count { it.status == TeleportRallyMemberStatus.ARRIVED }

    val acceptedCount: Int
        get() = onlineMembers.count { it.status == TeleportRallyMemberStatus.ACCEPTED }

    val declinedCount: Int
        get() = onlineMembers.count { it.status == TeleportRallyMemberStatus.DECLINED }

    val offlineSlurlSentCount: Int
        get() = offlineMembers.count { it.status == TeleportRallyMemberStatus.OFFLINE_SLURL_SENT }

    val pendingOrDeclinedOnlineIds: List<UUID>
        get() = onlineMembers
            .filter {
                it.status == TeleportRallyMemberStatus.INVITED ||
                    it.status == TeleportRallyMemberStatus.DECLINED
            }
            .map { it.agentId }

    val conferenceEligibleIds: List<UUID>
        get() = onlineMembers.map { it.agentId }

    val allOnlineArrived: Boolean
        get() = onlineTotalCount > 0 &&
            onlineMembers.all { it.status == TeleportRallyMemberStatus.ARRIVED }

    val hasQueuedOfflineSends: Boolean
        get() = offlineMembers.any { it.status == TeleportRallyMemberStatus.QUEUED }

    val progressPercent: Int
        get() = if (onlineTotalCount <= 0) {
            0
        } else {
            ((arrivedCount * 100) / onlineTotalCount).coerceIn(0, 100)
        }
}

/**
 * Pure-Kotlin session-scoped state tracker for batch teleport rallies.
 *
 * Correlates outgoing teleport lures and optional offline SLURL IMs with incoming
 * `ACCEPT_LURE` / `DENY_LURE` replies, live radar presence (`nearby` / `radarPresenceEvents`),
 * region transitions, connection drops, and the 15-minute inactivity timeout.
 */
class TeleportRallyTracker(
    private val clock: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> UUID = UUID::randomUUID,
) {
    private val _state = MutableStateFlow<TeleportRallyState?>(null)
    val state: StateFlow<TeleportRallyState?> = _state.asStateFlow()

    /**
     * Starts a new rally for [onlineTargets] and optional [offlineTargets] (when opt-in SLURL
     * fallback is enabled), capped at [ContactSets.MAX_BATCH_TELEPORT_RECIPIENTS] total entries.
     * Any online invitee already present in [nearbyAvatarIds] is immediately marked [TeleportRallyMemberStatus.ARRIVED].
     *
     * Returns the created [TeleportRallyState], or `null` if no valid recipients exist or all
     * online invitees are already present with no offline messages queued.
     */
    @Synchronized
    fun startRally(
        title: String,
        hostRegionName: String,
        hostSlurl: String,
        inviteMessage: String,
        onlineTargets: List<Pair<UUID, String>>,
        offlineTargets: List<Pair<UUID, String>> = emptyList(),
        nearbyAvatarIds: Set<UUID> = emptySet(),
        selfId: UUID? = null,
    ): TeleportRallyState? {
        val now = clock()
        val seen = HashSet<UUID>()
        val members = ArrayList<TeleportRallyMember>(ContactSets.MAX_BATCH_TELEPORT_RECIPIENTS)

        for ((id, name) in onlineTargets) {
            if (members.size >= ContactSets.MAX_BATCH_TELEPORT_RECIPIENTS) break
            if (id == Messages.NULL_UUID || id == selfId || !seen.add(id)) continue
            val initialStatus = if (id in nearbyAvatarIds) {
                TeleportRallyMemberStatus.ARRIVED
            } else {
                TeleportRallyMemberStatus.QUEUED
            }
            members.add(
                TeleportRallyMember(
                    agentId = id,
                    displayName = name.trim().ifEmpty { id.toString().take(8) },
                    isOnlineTarget = true,
                    status = initialStatus,
                    updatedAtMs = now,
                ),
            )
        }

        for ((id, name) in offlineTargets) {
            if (members.size >= ContactSets.MAX_BATCH_TELEPORT_RECIPIENTS) break
            if (id == Messages.NULL_UUID || id == selfId || !seen.add(id)) continue
            members.add(
                TeleportRallyMember(
                    agentId = id,
                    displayName = name.trim().ifEmpty { id.toString().take(8) },
                    isOnlineTarget = false,
                    status = TeleportRallyMemberStatus.QUEUED,
                    updatedAtMs = now,
                ),
            )
        }

        if (members.isEmpty()) {
            _state.value = null
            return null
        }

        val rally = TeleportRallyState(
            id = idGenerator(),
            title = title.trim(),
            hostRegionName = hostRegionName.trim(),
            hostSlurl = hostSlurl.trim(),
            inviteMessage = inviteMessage.trim(),
            startedAtMs = now,
            lastActivityMs = now,
            members = members,
        )
        if (shouldAutoClearOnCompletion(rally)) {
            _state.value = null
            return null
        }
        _state.value = rally
        return rally
    }

    /** Marks an online invitee as [TeleportRallyMemberStatus.INVITED] once the lure packet is sent. */
    @Synchronized
    fun markInvited(agentId: UUID) {
        val current = _state.value ?: return
        val now = clock()
        var changed = false
        val updated = current.members.map { member ->
            if (member.agentId == agentId && member.isOnlineTarget && member.status != TeleportRallyMemberStatus.ARRIVED) {
                changed = true
                member.copy(
                    status = TeleportRallyMemberStatus.INVITED,
                    updatedAtMs = now,
                    replyMessage = null,
                )
            } else {
                member
            }
        }
        if (!changed) return
        _state.value = current.copy(lastActivityMs = now, members = updated)
    }

    /** Marks a queued online invitee as [TeleportRallyMemberStatus.QUEUED] before resending a lure. */
    @Synchronized
    fun markRequeued(agentIds: Collection<UUID>) {
        val current = _state.value ?: return
        if (agentIds.isEmpty()) return
        val idSet = agentIds.toHashSet()
        val now = clock()
        var changed = false
        val updated = current.members.map { member ->
            if (member.agentId in idSet && member.isOnlineTarget && member.status != TeleportRallyMemberStatus.ARRIVED) {
                changed = true
                member.copy(
                    status = TeleportRallyMemberStatus.QUEUED,
                    updatedAtMs = now,
                    replyMessage = null,
                )
            } else {
                member
            }
        }
        if (!changed) return
        _state.value = current.copy(lastActivityMs = now, members = updated)
    }

    /** Marks an offline fallback recipient as [TeleportRallyMemberStatus.OFFLINE_SLURL_SENT]. */
    @Synchronized
    fun markOfflineSlurlSent(agentId: UUID) {
        val current = _state.value ?: return
        val now = clock()
        var changed = false
        val updated = current.members.map { member ->
            if (member.agentId == agentId && !member.isOnlineTarget) {
                changed = true
                member.copy(
                    status = TeleportRallyMemberStatus.OFFLINE_SLURL_SENT,
                    updatedAtMs = now,
                )
            } else {
                member
            }
        }
        if (!changed) return
        val next = current.copy(lastActivityMs = now, members = updated)
        _state.value = if (shouldAutoClearOnCompletion(next)) null else next
    }

    /** Applies an incoming `ACCEPT_LURE` or `DENY_LURE` reply to a matching rally member. */
    @Synchronized
    fun onLureReply(event: LureReplyEvent) {
        val current = _state.value ?: return
        val now = clock()
        var changed = false
        val updated = current.members.map { member ->
            if (member.agentId == event.fromAgentId && member.status != TeleportRallyMemberStatus.ARRIVED) {
                changed = true
                val nextStatus = if (event.accepted) {
                    TeleportRallyMemberStatus.ACCEPTED
                } else {
                    TeleportRallyMemberStatus.DECLINED
                }
                member.copy(
                    displayName = event.fromName?.takeIf { it.isNotBlank() } ?: member.displayName,
                    status = nextStatus,
                    updatedAtMs = now,
                    replyMessage = event.message?.takeIf { it.isNotBlank() },
                )
            } else {
                member
            }
        }
        if (!changed) return
        _state.value = current.copy(lastActivityMs = now, members = updated)
    }

    /** Marks any active rally members currently present in [nearbyAvatarIds] as [TeleportRallyMemberStatus.ARRIVED]. */
    @Synchronized
    fun onNearbyAvatars(nearbyAvatarIds: Set<UUID>) {
        val current = _state.value ?: return
        if (nearbyAvatarIds.isEmpty()) return
        val now = clock()
        var changed = false
        val updated = current.members.map { member ->
            if (member.agentId in nearbyAvatarIds && member.status != TeleportRallyMemberStatus.ARRIVED) {
                changed = true
                member.copy(
                    status = TeleportRallyMemberStatus.ARRIVED,
                    updatedAtMs = now,
                )
            } else {
                member
            }
        }
        if (!changed) return
        val next = current.copy(lastActivityMs = now, members = updated)
        _state.value = if (shouldAutoClearOnCompletion(next)) null else next
    }

    /** Correlates a live [RadarPresenceEvent] ENTER transition with an active rally invitee. */
    @Synchronized
    fun onRadarPresenceEvent(event: RadarPresenceEvent) {
        if (event.transition != RadarPresenceTransition.ENTER) return
        onNearbyAvatars(setOf(event.avatarId))
    }

    /** Automatically clears the active rally when the host moves to a different region. */
    @Synchronized
    fun onRegionChanged(newRegionName: String?) {
        val current = _state.value ?: return
        val normalized = newRegionName?.trim().orEmpty()
        if (normalized.isEmpty()) return
        if (current.hostRegionName.isNotEmpty() && !current.hostRegionName.equals(normalized, ignoreCase = true)) {
            _state.value = null
        }
    }

    /** Automatically clears the active rally when the session disconnects. */
    @Synchronized
    fun onConnectionStateChanged(connectionState: ConnectionState) {
        if (connectionState != ConnectionState.CONNECTED && _state.value != null) {
            _state.value = null
        }
    }

    /** Clears the active rally if [INACTIVITY_TIMEOUT_MS] has elapsed since [TeleportRallyState.lastActivityMs]. */
    @Synchronized
    fun expireIfStale(nowMs: Long = clock()): Boolean {
        val current = _state.value ?: return false
        if (nowMs - current.lastActivityMs >= INACTIVITY_TIMEOUT_MS) {
            _state.value = null
            return true
        }
        return false
    }

    /** Explicitly dismisses any active rally. */
    @Synchronized
    fun dismiss() {
        _state.value = null
    }

    private fun shouldAutoClearOnCompletion(rally: TeleportRallyState): Boolean = rally.allOnlineArrived && !rally.hasQueuedOfflineSends

    companion object {
        const val INACTIVITY_TIMEOUT_MS: Long = 15L * 60_000L
    }
}
