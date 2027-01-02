package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession
import app.linkpoint.viewer.data.GroupNotificationDeliveryMode
import app.linkpoint.viewer.data.GroupNotificationRule
import app.linkpoint.viewer.data.PersistedGroupSilence
import java.util.Locale
import java.util.UUID

/**
 * Resolves per-account alert filter state (live Do Not Disturb, live muted sender IDs,
 * per-account VIP friend membership, grid-scoped group notification rules, and per-account keyword
 * matchers) for a companion alt identified by its `accountScope`.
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

    fun groupNotificationRule(
        accountScope: String,
        groupId: UUID,
        nowMs: Long = System.currentTimeMillis(),
    ): GroupNotificationRule = if (isGroupMuted(accountScope, groupId, nowMs)) {
        GroupNotificationRule(deliveryMode = GroupNotificationDeliveryMode.MUTED)
    } else {
        GroupNotificationRule()
    }

    fun groupNotificationRuleForGrid(
        gridScope: String,
        groupId: UUID,
        nowMs: Long = System.currentTimeMillis(),
    ): GroupNotificationRule = if (isGroupMutedForGrid(gridScope, groupId, nowMs)) {
        GroupNotificationRule(deliveryMode = GroupNotificationDeliveryMode.MUTED)
    } else {
        GroupNotificationRule()
    }

    fun isGroupUntilRelogSnoozed(
        accountScope: String,
        groupId: UUID,
    ): Boolean = false

    fun isGroupUntilRelogSnoozedForGrid(
        gridScope: String,
        groupId: UUID,
    ): Boolean = false

    fun keywordMatcher(accountScope: String): KeywordAlertMatcher? = null

    fun avatarName(accountScope: String): String? = null
}

/**
 * Shared per-account filter policy for companion alt background notifications, foreground chimes,
 * spoken alerts, and headless companion sessions.
 *
 * - Live Do Not Disturb and muted sender IDs are read from each companion's [ViewerSession] via
 *   [sessionProvider]. If the session is absent (e.g. during detach), this policy fails safely to
 *   DND disabled and an empty mute set rather than falling back to the primary session.
 * - Per-account VIP friend sets are loaded lazily via [vipFriendIdsLoader] and cached in memory.
 * - Per-account keyword matchers are loaded lazily via [keywordConfigLoader], compiled with each
 *   companion's avatar name, and cached in memory until invalidated, evicted, or the resolved
 *   avatar name changes.
 * - Per-grid group notification rules reuse the primary in-memory rule and until-relog snooze state
 *   when the companion shares the active primary grid, and otherwise load/cache persisted rules via
 *   [groupNotificationRulesLoader] (falling back to [groupMuteRulesLoader] when absent).
 */
class CompanionAlertFilterPolicy(
    private val sessionProvider: (accountScope: String) -> ViewerSession?,
    private val vipFriendIdsLoader: (accountScope: String) -> Set<UUID>,
    private val gridScopeForAccount: (accountScope: String) -> String?,
    private val primaryGridScopeProvider: () -> String,
    private val primaryIsGroupMuted: (groupId: UUID, nowMs: Long) -> Boolean,
    private val groupMuteRulesLoader: (gridScope: String, nowMs: Long) -> Map<UUID, PersistedGroupSilence>,
    private val clock: () -> Long = System::currentTimeMillis,
    private val keywordConfigLoader: (accountScope: String) -> KeywordAlertConfig? = { null },
    private val avatarNameFallbackProvider: (accountScope: String) -> String? = { null },
    private val primaryGroupNotificationRule: (groupId: UUID, nowMs: Long) -> GroupNotificationRule = { groupId, nowMs ->
        if (primaryIsGroupMuted(groupId, nowMs)) {
            GroupNotificationRule(deliveryMode = GroupNotificationDeliveryMode.MUTED)
        } else {
            GroupNotificationRule()
        }
    },
    private val primaryIsGroupUntilRelogSnoozed: (groupId: UUID) -> Boolean = { false },
    private val groupNotificationRulesLoader: ((gridScope: String, nowMs: Long) -> Map<UUID, GroupNotificationRule>)? = null,
) : CompanionAlertFilterResolver {

    private data class CachedKeywordMatcher(
        val config: KeywordAlertConfig,
        val avatarName: String?,
        val matcher: KeywordAlertMatcher,
    )

    private val cacheLock = Any()
    private val vipFriendIdsCache = HashMap<String, Set<UUID>>()
    private val keywordMatcherCache = HashMap<String, CachedKeywordMatcher>()
    private var keywordMatcherGeneration = 0L
    private val accountGridScopeCache = HashMap<String, String>()
    private val groupMuteRulesCache = HashMap<String, Map<UUID, PersistedGroupSilence>>()
    private val groupNotificationRulesCache = HashMap<String, Map<UUID, GroupNotificationRule>>()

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
        val normalizedGrid = resolveAndCacheAccountGrid(accountScope) ?: return false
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
        val v2Loader = groupNotificationRulesLoader
        if (v2Loader != null) {
            val rule = resolveCachedGroupNotificationRules(normalizedGrid, effectiveNow, v2Loader)[groupId] ?: return false
            return rule.deliveryMode == GroupNotificationDeliveryMode.MUTED || rule.isSnoozedAt(effectiveNow)
        }
        val rules = resolveCachedGroupRules(normalizedGrid, effectiveNow)
        return rules[groupId]?.isActiveAt(effectiveNow) == true
    }

    override fun groupNotificationRule(
        accountScope: String,
        groupId: UUID,
        nowMs: Long,
    ): GroupNotificationRule {
        val normalizedGrid = resolveAndCacheAccountGrid(accountScope) ?: return GroupNotificationRule()
        return groupNotificationRuleForGrid(normalizedGrid, groupId, nowMs)
    }

    override fun groupNotificationRuleForGrid(
        gridScope: String,
        groupId: UUID,
        nowMs: Long,
    ): GroupNotificationRule {
        val normalizedGrid = gridScope.trim().lowercase(Locale.US)
        if (normalizedGrid.isEmpty()) return GroupNotificationRule()
        val effectiveNow = if (nowMs > 0L) nowMs else clock()
        val primaryGrid = primaryGridScopeProvider().trim().lowercase(Locale.US)
        if (primaryGrid.isNotEmpty() && normalizedGrid == primaryGrid) {
            return primaryGroupNotificationRule(groupId, effectiveNow)
        }
        val v2Loader = groupNotificationRulesLoader
        if (v2Loader != null) {
            return resolveCachedGroupNotificationRules(normalizedGrid, effectiveNow, v2Loader)[groupId]
                ?: GroupNotificationRule()
        }
        val legacyRule = resolveCachedGroupRules(normalizedGrid, effectiveNow)[groupId] ?: return GroupNotificationRule()
        return when (legacyRule) {
            PersistedGroupSilence.Indefinite -> GroupNotificationRule(deliveryMode = GroupNotificationDeliveryMode.MUTED)
            is PersistedGroupSilence.SnoozedUntil -> GroupNotificationRule(snoozedUntilMs = legacyRule.expiresAtMs)
        }
    }

    override fun isGroupUntilRelogSnoozed(
        accountScope: String,
        groupId: UUID,
    ): Boolean {
        val normalizedGrid = resolveAndCacheAccountGrid(accountScope) ?: return false
        return isGroupUntilRelogSnoozedForGrid(normalizedGrid, groupId)
    }

    override fun isGroupUntilRelogSnoozedForGrid(
        gridScope: String,
        groupId: UUID,
    ): Boolean {
        val normalizedGrid = gridScope.trim().lowercase(Locale.US)
        if (normalizedGrid.isEmpty()) return false
        val primaryGrid = primaryGridScopeProvider().trim().lowercase(Locale.US)
        if (primaryGrid.isNotEmpty() && normalizedGrid == primaryGrid) {
            return primaryIsGroupUntilRelogSnoozed(groupId)
        }
        return false
    }

    override fun avatarName(accountScope: String): String? = sessionProvider(accountScope)?.selfName?.takeIf { it.isNotBlank() }
        ?: avatarNameFallbackProvider(accountScope)?.takeIf { it.isNotBlank() }

    private fun resolveAndCacheAccountGrid(accountScope: String): String? {
        val resolvedGridScope = gridScopeForAccount(accountScope)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        val normalizedGrid = resolvedGridScope.lowercase(Locale.US)
        synchronized(cacheLock) {
            accountGridScopeCache[accountScope] = normalizedGrid
        }
        return normalizedGrid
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

    private fun resolveCachedGroupNotificationRules(
        normalizedGrid: String,
        nowMs: Long,
        loader: (gridScope: String, nowMs: Long) -> Map<UUID, GroupNotificationRule>,
    ): Map<UUID, GroupNotificationRule> {
        val existing = synchronized(cacheLock) { groupNotificationRulesCache[normalizedGrid] }
        if (existing != null) {
            if (!existing.values.any { it.snoozedUntilMs != null && it.snoozedUntilMs!! <= nowMs }) {
                return existing
            }
            val pruned = pruneExpiredNotificationRules(existing, nowMs)
            synchronized(cacheLock) {
                if (groupNotificationRulesCache[normalizedGrid] === existing) {
                    groupNotificationRulesCache[normalizedGrid] = pruned
                }
            }
            return pruned
        }
        val loaded = pruneExpiredNotificationRules(loader(normalizedGrid, nowMs), nowMs)
        synchronized(cacheLock) {
            groupNotificationRulesCache[normalizedGrid] = loaded
        }
        return loaded
    }

    private fun pruneExpiredNotificationRules(
        rules: Map<UUID, GroupNotificationRule>,
        nowMs: Long,
    ): Map<UUID, GroupNotificationRule> {
        if (rules.isEmpty()) return emptyMap()
        val pruned = LinkedHashMap<UUID, GroupNotificationRule>(rules.size)
        for ((groupId, rule) in rules) {
            val cleaned = rule.pruneExpiredSnooze(nowMs)
            if (!cleaned.isDefault()) {
                pruned[groupId] = cleaned
            }
        }
        return pruned
    }

    override fun keywordMatcher(accountScope: String): KeywordAlertMatcher? {
        val avatarName = avatarName(accountScope)
        val (cached, generation) = synchronized(cacheLock) {
            keywordMatcherCache[accountScope] to keywordMatcherGeneration
        }
        if (cached != null && cached.avatarName == avatarName) {
            return cached.matcher
        }
        val config = cached?.config ?: keywordConfigLoader(accountScope) ?: return null
        val compiled = KeywordAlertMatcher.compile(config, avatarName)
        synchronized(cacheLock) {
            if (keywordMatcherGeneration == generation) {
                keywordMatcherCache[accountScope] = CachedKeywordMatcher(
                    config = config,
                    avatarName = avatarName,
                    matcher = compiled,
                )
            }
        }
        return compiled
    }

    /**
     * Evicts cached VIP friend and keyword matcher state for [accountScope] and clears its
     * non-primary grid rule caches when no other cached companion account references that grid.
     */
    fun evictAccount(accountScope: String) {
        synchronized(cacheLock) {
            val _ = vipFriendIdsCache.remove(accountScope)
            val _ = keywordMatcherCache.remove(accountScope)
            keywordMatcherGeneration++
            val removedGrid = accountGridScopeCache.remove(accountScope)
            if (removedGrid != null && removedGrid !in accountGridScopeCache.values) {
                val _ = groupMuteRulesCache.remove(removedGrid)
                val _ = groupNotificationRulesCache.remove(removedGrid)
            }
        }
    }

    /** Invalidates cached keyword matchers for [accountScope], or all accounts when null. */
    fun invalidateKeywordMatcher(accountScope: String? = null) {
        synchronized(cacheLock) {
            keywordMatcherGeneration++
            if (accountScope == null) {
                keywordMatcherCache.clear()
            } else {
                val _ = keywordMatcherCache.remove(accountScope)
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

    /** Invalidates cached group mute and notification rules for [gridScope], or all grids when null. */
    fun invalidateGroupMuteRules(gridScope: String? = null) {
        synchronized(cacheLock) {
            if (gridScope == null) {
                groupMuteRulesCache.clear()
                groupNotificationRulesCache.clear()
            } else {
                val normalizedGrid = gridScope.trim().lowercase(Locale.US)
                val _ = groupMuteRulesCache.remove(normalizedGrid)
                val _ = groupNotificationRulesCache.remove(normalizedGrid)
            }
        }
    }

    /**
     * Invalidates cached group mute and notification rules for [gridScope] (when non-blank) and
     * evicts cached VIP friend sets, keyword matchers, and account-to-grid mappings for all
     * [accountIdentities] plus any cached accounts mapped to [gridScope].
     */
    fun invalidateGrid(
        gridScope: String?,
        accountIdentities: Collection<String> = emptyList(),
    ) {
        val normalizedGrid = gridScope?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }
        synchronized(cacheLock) {
            if (normalizedGrid != null) {
                val _ = groupMuteRulesCache.remove(normalizedGrid)
                val _ = groupNotificationRulesCache.remove(normalizedGrid)
            }
            val identitiesToEvict = LinkedHashSet<String>()
            for (identity in accountIdentities) {
                val trimmed = identity.trim()
                if (trimmed.isNotEmpty()) {
                    val _ = identitiesToEvict.add(trimmed)
                }
            }
            if (normalizedGrid != null) {
                for ((accountScope, cachedGrid) in accountGridScopeCache) {
                    if (cachedGrid == normalizedGrid) {
                        val _ = identitiesToEvict.add(accountScope)
                    }
                }
            }
            if (identitiesToEvict.isNotEmpty()) {
                keywordMatcherGeneration++
                for (identity in identitiesToEvict) {
                    val _ = vipFriendIdsCache.remove(identity)
                    val _ = keywordMatcherCache.remove(identity)
                    val _ = accountGridScopeCache.remove(identity)
                }
            }
        }
    }
}
