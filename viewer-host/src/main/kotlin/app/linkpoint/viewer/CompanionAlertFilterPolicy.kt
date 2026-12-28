package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession
import app.linkpoint.viewer.data.PersistedGroupSilence
import java.util.Locale
import java.util.UUID

/**
 * Resolves per-account alert filter state (live Do Not Disturb, live muted sender IDs,
 * per-account VIP friend membership, and grid-scoped group mute rules) for a companion alt
 * identified by its `accountScope`.
 */
interface CompanionAlertFilterResolver {
    fun isDoNotDisturb(accountScope: String): Boolean

    fun mutedIds(accountScope: String): Set<UUID>

    fun isVipFriend(
        accountScope: String,
        senderId: UUID,
    ): Boolean

    fun isGroupMuted(
        accountScope: String,
        groupId: UUID,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean

    fun isGroupMutedForGrid(
        gridScope: String,
        groupId: UUID,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = false
}

/**
 * Shared per-account filter policy for companion alt background notifications, foreground chimes,
 * spoken alerts, and headless companion sessions.
 *
 * - Live Do Not Disturb and muted sender IDs are read from each companion's [ViewerSession] via
 *   [sessionProvider]. If the session is absent (e.g. during detach), this policy fails safely to
 *   DND disabled and an empty mute set rather than falling back to the primary session.
 * - Per-account VIP friend sets are loaded lazily via [vipFriendIdsLoader] and cached in memory.
 * - Per-grid group mute rules reuse the primary in-memory silence state when the companion shares
 *   the active primary grid, and otherwise load/cache persisted rules via [groupMuteRulesLoader].
 */
class CompanionAlertFilterPolicy(
    private val sessionProvider: (accountScope: String) -> ViewerSession?,
    private val vipFriendIdsLoader: (accountScope: String) -> Set<UUID>,
    private val gridScopeForAccount: (accountScope: String) -> String?,
    private val primaryGridScopeProvider: () -> String,
    private val primaryIsGroupMuted: (groupId: UUID, nowMs: Long) -> Boolean,
    private val groupMuteRulesLoader: (gridScope: String, nowMs: Long) -> Map<UUID, PersistedGroupSilence>,
    private val clock: () -> Long = System::currentTimeMillis,
) : CompanionAlertFilterResolver {

    private val cacheLock = Any()
    private val vipFriendIdsCache = HashMap<String, Set<UUID>>()
    private val accountGridScopeCache = HashMap<String, String>()
    private val groupMuteRulesCache = HashMap<String, Map<UUID, PersistedGroupSilence>>()

    override fun isDoNotDisturb(accountScope: String): Boolean = sessionProvider(accountScope)?.doNotDisturb?.value ?: false

    override fun mutedIds(accountScope: String): Set<UUID> = sessionProvider(accountScope)?.mutedIds?.value ?: emptySet()

    override fun isVipFriend(
        accountScope: String,
        senderId: UUID,
    ): Boolean {
        val cached = synchronized(cacheLock) { vipFriendIdsCache[accountScope] }
        if (cached != null) {
            return senderId in cached
        }
        val loaded = vipFriendIdsLoader(accountScope).toSet()
        synchronized(cacheLock) {
            vipFriendIdsCache[accountScope] = loaded
        }
        return senderId in loaded
    }

    override fun isGroupMuted(
        accountScope: String,
        groupId: UUID,
        nowMs: Long,
    ): Boolean {
        val resolvedGridScope = gridScopeForAccount(accountScope)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return false
        val normalizedGrid = resolvedGridScope.lowercase(Locale.US)
        synchronized(cacheLock) {
            accountGridScopeCache[accountScope] = normalizedGrid
        }
        return isGroupMutedForGrid(normalizedGrid, groupId, nowMs)
    }

    override fun isGroupMutedForGrid(
        gridScope: String,
        groupId: UUID,
        nowMs: Long,
    ): Boolean {
        val normalizedGrid = gridScope.trim().lowercase(Locale.US)
        if (normalizedGrid.isEmpty()) return false
        val primaryGrid = primaryGridScopeProvider().trim().lowercase(Locale.US)
        if (primaryGrid.isNotEmpty() && normalizedGrid == primaryGrid) {
            return primaryIsGroupMuted(groupId, nowMs)
        }
        val effectiveNow = if (nowMs > 0L) nowMs else clock()
        val rules = resolveCachedGroupRules(normalizedGrid, effectiveNow)
        return rules[groupId]?.isActiveAt(effectiveNow) == true
    }

    private fun resolveCachedGroupRules(
        normalizedGrid: String,
        nowMs: Long,
    ): Map<UUID, PersistedGroupSilence> {
        val existing = synchronized(cacheLock) { groupMuteRulesCache[normalizedGrid] }
        if (existing != null) {
            if (!existing.values.any { !it.isActiveAt(nowMs) }) {
                return existing
            }
            val pruned = existing.filterValues { it.isActiveAt(nowMs) }
            synchronized(cacheLock) {
                if (groupMuteRulesCache[normalizedGrid] === existing) {
                    groupMuteRulesCache[normalizedGrid] = pruned
                }
            }
            return pruned
        }
        val loaded = groupMuteRulesLoader(normalizedGrid, nowMs)
            .filterValues { it.isActiveAt(nowMs) }
        synchronized(cacheLock) {
            groupMuteRulesCache[normalizedGrid] = loaded
        }
        return loaded
    }

    /**
     * Evicts cached VIP friend state for [accountScope] and clears its non-primary grid mute cache
     * when no other cached companion account references that grid.
     */
    fun evictAccount(accountScope: String) {
        synchronized(cacheLock) {
            val _ = vipFriendIdsCache.remove(accountScope)
            val removedGrid = accountGridScopeCache.remove(accountScope)
            if (removedGrid != null && removedGrid !in accountGridScopeCache.values) {
                val _ = groupMuteRulesCache.remove(removedGrid)
            }
        }
    }

    /** Invalidates cached VIP friend IDs for [accountScope], or all accounts when null. */
    fun invalidateVipFriends(accountScope: String? = null) {
        synchronized(cacheLock) {
            if (accountScope == null) {
                vipFriendIdsCache.clear()
            } else {
                val _ = vipFriendIdsCache.remove(accountScope)
            }
        }
    }

    /** Invalidates cached group mute rules for [gridScope], or all grids when null. */
    fun invalidateGroupMuteRules(gridScope: String? = null) {
        synchronized(cacheLock) {
            if (gridScope == null) {
                groupMuteRulesCache.clear()
            } else {
                val normalizedGrid = gridScope.trim().lowercase(Locale.US)
                val _ = groupMuteRulesCache.remove(normalizedGrid)
            }
        }
    }
}
