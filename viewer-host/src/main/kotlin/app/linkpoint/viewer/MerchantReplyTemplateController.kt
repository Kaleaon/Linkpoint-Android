package app.linkpoint.viewer

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.viewer.data.MerchantReplyTemplate
import app.linkpoint.viewer.data.MerchantReplyTemplateStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Coordinates per-account hydration, CRUD, reordering, and lifecycle cleanup for
 * [MerchantReplyTemplateStore] so merchant IM reply templates remain strictly isolated by grid
 * and account scope.
 */
class MerchantReplyTemplateController(
    private val store: MerchantReplyTemplateStore,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val lock = Any()
    private var activeAccountKey: String = ""
    private var hydratedAccountKey: String? = null
    private var hydratingAccountKey: String? = null
    private var hydrationJob: Job? = null
    private var openPanelCount: Int = 0
    private val pendingWriteJobsByAccount = HashMap<String, MutableSet<Job>>()

    private val _templates = MutableStateFlow<List<MerchantReplyTemplate>>(emptyList())
    val templates: StateFlow<List<MerchantReplyTemplate>> = _templates.asStateFlow()

    fun bindAccount(accountKey: String) {
        val normalized = accountKey.trim()
        synchronized(lock) {
            val changed = activeAccountKey != normalized
            activeAccountKey = normalized
            if (changed || normalized.isEmpty()) {
                hydrationJob?.cancel()
                hydrationJob = null
                hydratingAccountKey = null
                hydratedAccountKey = null
                _templates.value = emptyList()
            }
            if (openPanelCount > 0 && normalized.isNotEmpty()) {
                ensureHydratedLocked()
            }
        }
    }

    fun ensureHydrated() {
        synchronized(lock) {
            ensureHydratedLocked()
        }
    }

    fun onPanelOpened() {
        synchronized(lock) {
            openPanelCount += 1
            ensureHydratedLocked()
        }
    }

    fun onPanelClosed() {
        synchronized(lock) {
            if (openPanelCount > 0) {
                openPanelCount -= 1
            }
        }
    }

    fun upsertTemplate(
        id: String?,
        label: String,
        body: String,
    ): Boolean {
        val cleanLabel = label.trim().take(MerchantReplyTemplate.MAX_LABEL_LENGTH)
        val cleanBody = body.trim().take(MerchantReplyTemplate.MAX_BODY_LENGTH)
        if (cleanLabel.isEmpty() || cleanBody.isEmpty()) return false
        return mutateTemplates { current ->
            val targetId = id?.trim()?.takeIf { it.isNotEmpty() } ?: "tpl_${UUID.randomUUID()}"
            val updated = MerchantReplyTemplate(
                id = targetId,
                label = cleanLabel,
                body = cleanBody,
            )
            val idx = current.indexOfFirst { it.id == targetId }
            if (idx >= 0) {
                current.toMutableList().apply { set(idx, updated) }
            } else {
                current + updated
            }
        }
    }

    fun deleteTemplate(id: String): Boolean {
        val targetId = id.trim()
        if (targetId.isEmpty()) return false
        return mutateTemplates { current ->
            current.filterNot { it.id == targetId }
        }
    }

    fun moveTemplate(
        id: String,
        delta: Int,
    ): Boolean {
        if (delta == 0) return false
        val targetId = id.trim()
        if (targetId.isEmpty()) return false
        return mutateTemplates { current ->
            val index = current.indexOfFirst { it.id == targetId }
            if (index < 0) return@mutateTemplates current
            val newIndex = (index + delta).coerceIn(0, current.lastIndex)
            if (newIndex == index) return@mutateTemplates current
            current.toMutableList().apply {
                val item = removeAt(index)
                add(newIndex, item)
            }
        }
    }

    fun clearAccount(accountScope: String) {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return
        val targetScope = MerchantReplyTemplateStore.sanitizeScope(normalized)
        val jobsToCancel: List<Job>
        synchronized(lock) {
            jobsToCancel = pendingWriteJobsByAccount.remove(targetScope)?.toList().orEmpty()
            if (activeAccountKey.isNotEmpty() &&
                MerchantReplyTemplateStore.sanitizeScope(activeAccountKey) == targetScope
            ) {
                hydrationJob?.cancel()
                hydrationJob = null
                hydratingAccountKey = null
                hydratedAccountKey = null
                _templates.value = emptyList()
            }
        }
        jobsToCancel.forEach { it.cancel() }
        val _ = store.clearAccount(normalized)
    }

    fun clearGrid(gridKey: String) {
        val normalized = gridKey.trim()
        if (normalized.isEmpty()) return
        val jobsToCancel = ArrayList<Job>()
        synchronized(lock) {
            val matchingScopes = pendingWriteJobsByAccount.keys.filter { scopeKey ->
                MerchantReplyTemplateStore.matchesGrid(scopeKey, normalized)
            }
            for (scopeKey in matchingScopes) {
                pendingWriteJobsByAccount.remove(scopeKey)?.let { jobsToCancel.addAll(it) }
            }
            if (activeAccountKey.isNotEmpty() &&
                MerchantReplyTemplateStore.matchesGrid(activeAccountKey, normalized)
            ) {
                hydrationJob?.cancel()
                hydrationJob = null
                hydratingAccountKey = null
                hydratedAccountKey = null
                _templates.value = emptyList()
            }
        }
        jobsToCancel.forEach { it.cancel() }
        val _ = store.clearGrid(normalized)
    }

    fun reset() {
        synchronized(lock) {
            hydrationJob?.cancel()
            hydrationJob = null
            hydratingAccountKey = null
            hydratedAccountKey = null
            activeAccountKey = ""
            _templates.value = emptyList()
        }
    }

    fun trimMemory(tier: MemoryTrimTier) {
        synchronized(lock) {
            if (tier.isAggressive && openPanelCount == 0) {
                hydrationJob?.cancel()
                hydrationJob = null
                hydratingAccountKey = null
                hydratedAccountKey = null
                _templates.value = emptyList()
            }
        }
    }

    @androidx.annotation.VisibleForTesting
    internal suspend fun awaitPendingOperationsForTesting() {
        val jobs = synchronized(lock) {
            val list = ArrayList<Job>()
            hydrationJob?.let { list.add(it) }
            for (set in pendingWriteJobsByAccount.values) {
                list.addAll(set)
            }
            list
        }
        for (job in jobs) {
            job.join()
        }
    }

    private fun ensureHydratedLocked() {
        val targetKey = activeAccountKey
        if (targetKey.isEmpty()) return
        if (hydratedAccountKey == targetKey) return
        if (hydrationJob?.isActive == true && hydratingAccountKey == targetKey) return
        hydrationJob?.cancel()
        hydratingAccountKey = targetKey
        hydrationJob = scope.launch(ioDispatcher) {
            val loaded = store.load(targetKey)
            synchronized(lock) {
                if (activeAccountKey != targetKey || hydratingAccountKey != targetKey) return@launch
                hydratedAccountKey = targetKey
                hydratingAccountKey = null
                hydrationJob = null
                _templates.value = loaded
            }
        }
    }

    private fun mutateTemplates(
        transform: (List<MerchantReplyTemplate>) -> List<MerchantReplyTemplate>,
    ): Boolean {
        val accountToSave: String
        val sanitized: List<MerchantReplyTemplate>
        val epoch: MerchantReplyTemplateStore.WriteEpoch
        synchronized(lock) {
            accountToSave = activeAccountKey
            if (accountToSave.isEmpty()) return false
            val base = if (hydratedAccountKey == accountToSave) {
                _templates.value
            } else {
                val loaded = store.load(accountToSave)
                hydratedAccountKey = accountToSave
                hydratingAccountKey = null
                hydrationJob?.cancel()
                hydrationJob = null
                loaded
            }
            val next = MerchantReplyTemplate.sanitizeList(transform(base))
            if (next == base && _templates.value == base) {
                return false
            }
            _templates.value = next
            sanitized = next
            epoch = store.reserveWriteEpoch(accountToSave)
        }
        val scopeKey = MerchantReplyTemplateStore.sanitizeScope(accountToSave)
        val writeJob = scope.launch(ioDispatcher) {
            val _ = store.save(accountToSave, sanitized, expectedEpoch = epoch)
        }
        synchronized(lock) {
            val _ = pendingWriteJobsByAccount.getOrPut(scopeKey) { LinkedHashSet() }.add(writeJob)
        }
        val _ = writeJob.invokeOnCompletion {
            synchronized(lock) {
                val set = pendingWriteJobsByAccount[scopeKey]
                if (set != null) {
                    val _ = set.remove(writeJob)
                    if (set.isEmpty()) {
                        val _ = pendingWriteJobsByAccount.remove(scopeKey)
                    }
                }
            }
        }
        return true
    }
}
