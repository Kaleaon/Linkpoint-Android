package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.viewer.data.GroupTitleAssignment
import app.linkpoint.viewer.data.GroupTitleRegionRuleReducer
import app.linkpoint.viewer.data.GroupTitleRegionRuleStore
import app.linkpoint.viewer.data.GroupTitleRegionRulesSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Coordinates per-account/per-grid group title region auto-switch rules and applies matching
 * region or default group+role title assignments on simulator region transitions.
 *
 * Respects RLVa `@setgroup` restrictions silently (never bypassing protocol checks or emitting
 * error spam) and ignores stale rules referencing groups the resident has left.
 */
class GroupTitleRegionCoordinator(
    private val store: GroupTitleRegionRuleStore,
    private val canSetGroupProvider: () -> Boolean,
    private val activeGroupIdProvider: () -> UUID?,
    private val groupTitlesProvider: () -> Map<UUID, List<GroupTitle>>,
    private val activateGroupAction: (UUID?) -> Boolean,
    private val updateGroupTitleAction: (UUID, UUID) -> Unit,
    private val scope: CoroutineScope? = null,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private data class AppliedRegionKey(
        val accountScope: String,
        val regionHandle: Long,
        val normalizedRegionName: String,
    )

    private var currentRules: GroupTitleRegionRulesSnapshot = GroupTitleRegionRulesSnapshot()
    private var lastAppliedRegionKey: AppliedRegionKey? = null

    private val _rules = MutableStateFlow(GroupTitleRegionRulesSnapshot())
    val rules: StateFlow<GroupTitleRegionRulesSnapshot> = _rules.asStateFlow()

    private val _hydrationRevision = MutableStateFlow(0L)
    internal val hydrationRevision: StateFlow<Long> = _hydrationRevision.asStateFlow()

    private val snapshotStore = AsyncAccountSnapshotStore(
        loadFromDisk = store::load,
        saveToDisk = store::save,
        clearAccountOnDisk = store::clearAccount,
        clearGridOnDisk = store::clearGrid,
        matchesGrid = GroupTitleRegionRuleStore::matchesGrid,
        currentSnapshot = { currentRules },
        publishSnapshot = { snapshot, fromHydration ->
            currentRules = snapshot
            _rules.value = snapshot
            if (fromHydration) {
                _hydrationRevision.value += 1L
            }
        },
        onAccountCleared = {
            currentRules = GroupTitleRegionRulesSnapshot()
            lastAppliedRegionKey = null
            _rules.value = currentRules
        },
        onDehydrated = {
            currentRules = GroupTitleRegionRulesSnapshot()
            lastAppliedRegionKey = null
            _rules.value = currentRules
        },
        scope = scope,
        ioDispatcher = ioDispatcher,
    )

    val isAccountBound: Boolean
        get() = snapshotStore.isAccountBound

    fun bindAccount(accountScope: String) {
        synchronized(snapshotStore.lock) {
            lastAppliedRegionKey = null
        }
        snapshotStore.bindAccount(accountScope)
        snapshotStore.ensureHydrated()
    }

    fun setAutoSwitchEnabled(enabled: Boolean) {
        val _ = snapshotStore.mutate { current ->
            GroupTitleRegionRuleReducer.setAutoSwitchEnabled(current, enabled)
        }
    }

    fun assignRegion(
        regionName: String,
        groupId: UUID,
        roleId: UUID,
    ) {
        val _ = snapshotStore.mutate { current ->
            GroupTitleRegionRuleReducer.assignRegion(current, regionName, groupId, roleId)
        }
    }

    fun clearRegion(regionName: String) {
        val _ = snapshotStore.mutate { current ->
            GroupTitleRegionRuleReducer.clearRegion(current, regionName)
        }
    }

    fun setDefaultAssignment(
        groupId: UUID?,
        roleId: UUID?,
    ) {
        val assignment = if (groupId != null && roleId != null) {
            GroupTitleAssignment(groupId = groupId, roleId = roleId)
        } else {
            null
        }
        val _ = snapshotStore.mutate { current ->
            GroupTitleRegionRuleReducer.setDefault(current, assignment)
        }
    }

    fun toggleDefaultAssignment(
        groupId: UUID,
        roleId: UUID,
    ) {
        val _ = snapshotStore.mutate { current ->
            GroupTitleRegionRuleReducer.toggleDefault(current, groupId, roleId)
        }
    }

    /**
     * Evaluates whether a region entry or initial group-list arrival should auto-switch the
     * resident's active group and role title.
     *
     * Returns `true` if a protocol group/title update was dispatched, `false` otherwise.
     */
    fun onSessionRegionOrGroupsChanged(
        connectionState: ConnectionState,
        region: RegionInfo?,
        groups: List<GroupInfo>,
    ): Boolean {
        if (connectionState != ConnectionState.CONNECTED || region == null) {
            synchronized(snapshotStore.lock) {
                lastAppliedRegionKey = null
            }
            return false
        }
        val regionName = region.name.orEmpty()
        val normalizedRegion = GroupTitleRegionRuleReducer.normalizeRegionName(regionName)
        if (normalizedRegion.isEmpty() || groups.isEmpty()) {
            return false
        }
        val (snapshot, shouldEvaluate) = synchronized(snapshotStore.lock) {
            val accountScope = snapshotStore.boundAccountScopeOrNull()
                ?: return@synchronized (currentRules to false)
            if (snapshotStore.isAsyncMode && !snapshotStore.isBoundAccountHydrated()) {
                return@synchronized (currentRules to false)
            }
            val key = AppliedRegionKey(
                accountScope = accountScope,
                regionHandle = region.handle,
                normalizedRegionName = normalizedRegion,
            )
            if (lastAppliedRegionKey == key) {
                return@synchronized (currentRules to false)
            }
            lastAppliedRegionKey = key
            currentRules to true
        }
        if (!shouldEvaluate) return false

        val target = GroupTitleRegionRuleReducer.resolveForRegion(snapshot, regionName)
            ?: return false
        if (groups.none { it.id == target.groupId }) {
            // Stale rule referencing a group the resident has left: ignore gracefully.
            return false
        }
        if (!canSetGroupProvider()) {
            // RLVa @setgroup=n active: skip protocol updates silently while keeping saved rules intact.
            return false
        }

        val currentActiveGroupId = activeGroupIdProvider()
        val sameGroup = currentActiveGroupId == target.groupId
        val selectedRoleId = groupTitlesProvider()[target.groupId]
            ?.firstOrNull { it.selected }
            ?.roleId
        val sameRole = selectedRoleId == target.roleId
        if (sameGroup && sameRole) {
            return false
        }

        return runCatching {
            if (!sameGroup) {
                val activated = activateGroupAction(target.groupId)
                if (!activated) return@runCatching false
            }
            updateGroupTitleAction(target.groupId, target.roleId)
            true
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            false
        }
    }

    fun evictAccountInMemory(accountScope: String) {
        synchronized(snapshotStore.lock) {
            lastAppliedRegionKey = null
        }
        snapshotStore.evictAccountInMemory(accountScope)
    }

    suspend fun clearAccountAndAwait(accountScope: String) {
        synchronized(snapshotStore.lock) {
            lastAppliedRegionKey = null
        }
        snapshotStore.clearAccountAndAwait(accountScope)
    }

    suspend fun clearGridAndAwait(gridCacheKey: String) {
        synchronized(snapshotStore.lock) {
            lastAppliedRegionKey = null
        }
        snapshotStore.clearGridAndAwait(gridCacheKey)
    }

    fun reset() {
        synchronized(snapshotStore.lock) {
            lastAppliedRegionKey = null
        }
        snapshotStore.reset()
    }
}
