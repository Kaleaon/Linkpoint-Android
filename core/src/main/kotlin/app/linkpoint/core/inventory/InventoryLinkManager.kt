package app.linkpoint.core.inventory

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableLayerOrderCodec
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Messages
import app.linkpoint.core.util.DEFAULT_ASSET_BATCH_CONCURRENCY
import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.core.util.mapBoundedParallel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import java.util.UUID
import java.util.concurrent.atomic.AtomicReferenceArray

/** Scope filter for the Broken Links view in Link Manager. */
enum class BrokenLinkScope {
    MY_OUTFITS,
    ALL_INVENTORY,
}

/** Classification of why an inventory link is considered broken. */
enum class BrokenLinkReason {
    NULL_OR_ZERO_TARGET,
    SELF_OR_CYCLE,
    TARGET_MISSING,
}

/** A reverse-link match pointing to a target item or folder UUID. */
data class LinkMatch(
    val linkItem: InventoryItem,
    val parentFolderId: UUID,
    val parentFolderName: String,
    val folderBreadcrumb: String,
    val isInCurrentOutfit: Boolean,
    val isInLibrary: Boolean,
    val isInMyOutfits: Boolean,
    val preservesWearableLayerOrder: Boolean,
    val isInTrash: Boolean = false,
    val isInUserProtectedFolder: Boolean = false,
) {
    /** True when this link can be safely replaced or deleted in bulk operations. */
    val isMutableInBulk: Boolean
        get() = !isInCurrentOutfit && !isInLibrary && !isInTrash && !isInUserProtectedFolder
}

/** A confirmed dangling `AT_LINK` or `AT_LINK_FOLDER` entry. */
data class BrokenLinkEntry(
    val linkItem: InventoryItem,
    val missingTargetId: UUID?,
    val isFolderLink: Boolean,
    val parentFolderId: UUID,
    val parentFolderName: String,
    val folderBreadcrumb: String,
    val isInCurrentOutfit: Boolean,
    val isInLibrary: Boolean,
    val isInMyOutfits: Boolean,
    val reason: BrokenLinkReason,
    val isInTrash: Boolean = false,
    val isInUserProtectedFolder: Boolean = false,
) {
    /** True when this broken link can be safely deleted in bulk operations. */
    val isDeletableInBulk: Boolean
        get() = !isInCurrentOutfit && !isInLibrary && !isInTrash && !isInUserProtectedFolder
}

/** Incremental progress snapshot emitted between folder batch chunks. */
data class LinkBulkProgress(
    val completedFolders: Int,
    val totalFolders: Int,
    val succeededCount: Int,
    val skippedCount: Int,
    val failedCount: Int,
    val currentFolderName: String? = null,
)

/** Structured failure kind for a bulk inventory link operation. */
enum class LinkBulkFailureKind {
    PARTIAL_CREATE,
    CREATE_FAILED,
    PARTIAL_DELETE,
    REMOVE_OLD_FAILED,
    DELETE_FAILED,
    UNEXPECTED_DELETE_FAILED,
    UNEXPECTED_REPLACE_FAILED,
}

/**
 * Pure-JVM typed failure entry for [LinkBulkOperationResult], formatted to localized Android
 * string resources in `:app` while preserving raw English [debugMessage] for telemetry/logs.
 */
data class LinkBulkOperationError(
    val kind: LinkBulkFailureKind,
    val folderId: UUID? = null,
    val folderName: String? = null,
    val detail: String? = null,
) {
    /** Raw English diagnostic message preserved for telemetry logs and bug reports. */
    val debugMessage: String
        get() {
            val target = folderName ?: folderId?.toString()
            return detail?.takeIf { it.isNotBlank() } ?: when (kind) {
                LinkBulkFailureKind.PARTIAL_CREATE -> "Partial link creation failure in ${target ?: "folder"}"
                LinkBulkFailureKind.CREATE_FAILED -> "Could not create replacement links in ${target ?: "folder"}"
                LinkBulkFailureKind.PARTIAL_DELETE -> "Partial link delete failure in ${target ?: "folder"}"
                LinkBulkFailureKind.REMOVE_OLD_FAILED -> "Could not remove old links in ${target ?: "folder"}"
                LinkBulkFailureKind.DELETE_FAILED -> "Could not delete links in ${target ?: "folder"}"
                LinkBulkFailureKind.UNEXPECTED_DELETE_FAILED -> "Link deletion failed"
                LinkBulkFailureKind.UNEXPECTED_REPLACE_FAILED -> "Link replacement failed"
            }
        }
}

/** A group of existing item links to retarget to a shared [replacementTarget]. */
data class LinkReplacementBatch(
    val links: List<InventoryItem>,
    val replacementTarget: InventoryItem,
)

/** Exact terminal outcome for a bulk link replace or delete operation. */
data class LinkBulkOperationResult(
    val succeededCount: Int,
    val skippedCount: Int,
    val failedCount: Int,
    val cancelled: Boolean,
    val affectedFolderIds: Set<UUID>,
    val errors: List<LinkBulkOperationError> = emptyList(),
)

/**
 * Pure, on-demand reverse-link scanner and broken-link classifier over loaded [InventoryState]
 * entries. Intentionally does not add a persistent reverse-link map to [InventoryState].
 */
object InventoryLinkScanner {
    const val ASSET_CLOTHING: Int = 5
    const val ASSET_BODY_PART: Int = 13
    const val ASSET_LINK: Int = 24
    const val ASSET_LINK_FOLDER: Int = 25
    const val INV_TYPE_WEARABLE: Int = 18
    const val FOLDER_TYPE_MY_OUTFITS: Int = 48

    private val ZERO_UUID: UUID = UUID(0L, 0L)
    private const val CANCELLATION_CHECK_MASK: Int = 0x3F

    private fun linkMatchComparator(): Comparator<LinkMatch> {
        val collator = LocaleCollation.stringComparator()
        return compareBy<LinkMatch>({ !it.isMutableInBulk }, { !it.isInMyOutfits })
            .thenBy(collator) { it.folderBreadcrumb }
            .thenBy(collator) { it.linkItem.name }
    }

    private fun brokenLinkComparator(): Comparator<BrokenLinkEntry> {
        val collator = LocaleCollation.stringComparator()
        return compareBy<BrokenLinkEntry>({ !it.isDeletableInBulk }, { !it.isInMyOutfits })
            .thenBy(collator) { it.folderBreadcrumb }
            .thenBy(collator) { it.linkItem.name }
    }

    private inline fun checkActive(isActive: () -> Boolean) {
        if (!isActive()) throw CancellationException()
    }

    /**
     * Scan all currently loaded folders in [state] and return every `AT_LINK` or `AT_LINK_FOLDER`
     * item pointing to [targetId] (directly via `assetId`, via resolved chain target, or by exact
     * broken-link `item.id` when [targetId] is a broken link with null/zero `assetId`).
     */
    fun findAllLinks(
        state: InventoryState,
        targetId: UUID,
        isActive: () -> Boolean = { true },
    ): List<LinkMatch> {
        checkActive(isActive)
        val myOutfitsId = state.personalSystemFolderId(FOLDER_TYPE_MY_OUTFITS)
        val matches = ArrayList<LinkMatch>()
        val seenLinkIds = HashSet<UUID>()
        val breadcrumbCache = HashMap<UUID, String>()

        var inspectedItems = 0
        for ((folderId, folderItems) in state.items) {
            checkActive(isActive)
            for (item in folderItems) {
                if ((inspectedItems++ and CANCELLATION_CHECK_MASK) == 0) {
                    checkActive(isActive)
                }
                if (!item.isLink) continue
                if (state.isItemInTrash(item)) continue
                val pointsToTarget = when (item.assetType) {
                    ASSET_LINK_FOLDER -> item.assetId == targetId || item.id == targetId

                    ASSET_LINK -> {
                        item.assetId == targetId ||
                            state.linkTargetId(item) == targetId ||
                            ((item.assetId == null || item.assetId == ZERO_UUID) && item.id == targetId)
                    }

                    else -> false
                }
                if (!pointsToTarget) continue
                if (!seenLinkIds.add(item.id)) continue

                val parentId = item.parentId
                val parentFolderName = state.folders[parentId]?.name?.ifBlank { "Folder" }
                    ?: state.folders[folderId]?.name?.ifBlank { "Folder" }
                    ?: "Inventory"
                val breadcrumb = breadcrumbCache.getOrPut(parentId) { folderBreadcrumb(state, parentId) }
                val inCof = state.isItemInCurrentOutfit(item)
                val inLib = state.isLibraryItem(item) || state.isLibraryFolder(parentId)
                val inMyOutfits = myOutfitsId != null && state.isInSubtree(parentId, myOutfitsId)
                val inUserProtected = isFolderInUserProtectedSubtree(state, parentId)

                matches += LinkMatch(
                    linkItem = item,
                    parentFolderId = parentId,
                    parentFolderName = parentFolderName,
                    folderBreadcrumb = breadcrumb,
                    isInCurrentOutfit = inCof,
                    isInLibrary = inLib,
                    isInMyOutfits = inMyOutfits,
                    preservesWearableLayerOrder = hasStackableWearableLayerOrder(item, state.resolveItem(item)),
                    isInUserProtectedFolder = inUserProtected,
                )
            }
        }

        checkActive(isActive)
        matches.sortWith(linkMatchComparator())
        return matches
    }

    /**
     * Scan loaded personal folders in [state] and return confirmed broken `AT_LINK` and
     * `AT_LINK_FOLDER` entries matching [scope].
     *
     * Safety guardrail: when [isCrawlComplete] is `false`, an unresolved link is NEVER marked
     * broken unless its `assetId` is null, [ZERO_UUID], self-referencing, or part of a cycle.
     */
    fun findBrokenLinks(
        state: InventoryState,
        scope: BrokenLinkScope,
        isCrawlComplete: Boolean,
        isActive: () -> Boolean = { true },
    ): List<BrokenLinkEntry> {
        checkActive(isActive)
        val myOutfitsId = state.personalSystemFolderId(FOLDER_TYPE_MY_OUTFITS)
        if (scope == BrokenLinkScope.MY_OUTFITS && myOutfitsId == null) {
            return emptyList()
        }
        val broken = ArrayList<BrokenLinkEntry>()
        val seenLinkIds = HashSet<UUID>()
        val breadcrumbCache = HashMap<UUID, String>()

        if (scope == BrokenLinkScope.MY_OUTFITS) {
            val myOutfitsSubtreeIds = collectPersonalSubtreeFolderIds(state, myOutfitsId!!, isActive)
            for (folderId in myOutfitsSubtreeIds) {
                checkActive(isActive)
                val folderItems = state.items[folderId] ?: continue
                scanFolderBrokenLinks(
                    state = state,
                    folderId = folderId,
                    folderItems = folderItems,
                    isCrawlComplete = isCrawlComplete,
                    myOutfitsId = myOutfitsId,
                    myOutfitsSubtreeIds = myOutfitsSubtreeIds,
                    seenLinkIds = seenLinkIds,
                    breadcrumbCache = breadcrumbCache,
                    isActive = isActive,
                    out = broken,
                )
            }
        } else {
            for ((folderId, folderItems) in state.items) {
                checkActive(isActive)
                if (state.isLibraryFolder(folderId)) continue
                scanFolderBrokenLinks(
                    state = state,
                    folderId = folderId,
                    folderItems = folderItems,
                    isCrawlComplete = isCrawlComplete,
                    myOutfitsId = myOutfitsId,
                    myOutfitsSubtreeIds = null,
                    seenLinkIds = seenLinkIds,
                    breadcrumbCache = breadcrumbCache,
                    isActive = isActive,
                    out = broken,
                )
            }
        }

        checkActive(isActive)
        broken.sortWith(brokenLinkComparator())
        return broken
    }

    private fun collectPersonalSubtreeFolderIds(
        state: InventoryState,
        rootFolderId: UUID,
        isActive: () -> Boolean = { true },
    ): Set<UUID> {
        if (state.isLibraryFolder(rootFolderId) || state.isFolderInTrash(rootFolderId)) {
            return emptySet()
        }
        val subtreeIds = LinkedHashSet<UUID>()
        val queue = ArrayDeque<UUID>()
        val _ = subtreeIds.add(rootFolderId)
        queue.addLast(rootFolderId)
        while (queue.isNotEmpty()) {
            checkActive(isActive)
            val currentId = queue.removeFirst()
            for (child in state.children(currentId)) {
                val childId = child.id
                if (state.isLibraryFolder(childId) || state.isFolderInTrash(childId)) continue
                if (subtreeIds.add(childId)) {
                    queue.addLast(childId)
                }
            }
        }
        return subtreeIds
    }

    private fun scanFolderBrokenLinks(
        state: InventoryState,
        folderId: UUID,
        folderItems: List<InventoryItem>,
        isCrawlComplete: Boolean,
        myOutfitsId: UUID?,
        myOutfitsSubtreeIds: Set<UUID>?,
        seenLinkIds: HashSet<UUID>,
        breadcrumbCache: HashMap<UUID, String>,
        isActive: () -> Boolean,
        out: MutableList<BrokenLinkEntry>,
    ) {
        var inspectedItems = 0
        for (item in folderItems) {
            if ((inspectedItems++ and CANCELLATION_CHECK_MASK) == 0) {
                checkActive(isActive)
            }
            if (!item.isLink) continue
            if (state.isItemInTrash(item)) continue
            val parentId = item.parentId
            if (state.isLibraryItem(item) || state.isLibraryFolder(parentId)) continue

            val inMyOutfits = when {
                myOutfitsSubtreeIds != null -> parentId in myOutfitsSubtreeIds
                myOutfitsId != null -> state.isInSubtree(parentId, myOutfitsId)
                else -> false
            }
            if (myOutfitsSubtreeIds != null && !inMyOutfits) continue

            val reason = classifyBrokenLink(state, item, isCrawlComplete) ?: continue
            if (!seenLinkIds.add(item.id)) continue

            val parentFolderName = state.folders[parentId]?.name?.ifBlank { "Folder" }
                ?: state.folders[folderId]?.name?.ifBlank { "Folder" }
                ?: "Inventory"
            val breadcrumb = breadcrumbCache.getOrPut(parentId) { folderBreadcrumb(state, parentId) }
            val inCof = state.isItemInCurrentOutfit(item)
            val inUserProtected = isFolderInUserProtectedSubtree(state, parentId)

            out += BrokenLinkEntry(
                linkItem = item,
                missingTargetId = item.assetId,
                isFolderLink = item.assetType == ASSET_LINK_FOLDER,
                parentFolderId = parentId,
                parentFolderName = parentFolderName,
                folderBreadcrumb = breadcrumb,
                isInCurrentOutfit = inCof,
                isInLibrary = false,
                isInMyOutfits = inMyOutfits,
                reason = reason,
                isInUserProtectedFolder = inUserProtected,
            )
        }
    }

    /**
     * Build the [AisLinkRequest] for replacing [existingLink] with a link to [replacementTarget],
     * preserving `@<type_code><layer_index>` descriptions on stackable wearable links.
     */
    fun buildReplacementLinkRequest(
        existingLink: InventoryItem,
        replacementTarget: InventoryItem,
    ): AisLinkRequest {
        require(existingLink.assetType == ASSET_LINK) {
            "Cannot build an item link replacement for non-item link assetType=${existingLink.assetType}."
        }
        require(!replacementTarget.isLink) {
            "Replacement target cannot be another link."
        }
        val resolvedInvType = if (
            replacementTarget.assetType == ASSET_CLOTHING ||
            replacementTarget.assetType == ASSET_BODY_PART
        ) {
            INV_TYPE_WEARABLE
        } else {
            replacementTarget.invType
        }
        val preservedDescription = resolveReplacementDescription(existingLink, replacementTarget)
        return AisLinkRequest(
            targetId = replacementTarget.id.toString(),
            assetType = ASSET_LINK,
            invType = resolvedInvType,
            name = replacementTarget.name,
            description = preservedDescription,
        )
    }

    private fun resolveStackableClothingSlot(item: InventoryItem): WearableType? {
        if (item.assetType != ASSET_CLOTHING) return null
        return WearableType.fromCode(item.flags and 0xFF)
            ?.takeIf { !it.isBodyPart && it.allowsMultipleLayers }
    }

    /**
     * True when [link] is an `AT_LINK` carrying a valid stackable `@<type_code><layer_index>`
     * layer-order token that matches [resolvedTarget] (or [link]'s own wearable metadata when
     * [resolvedTarget] is null or still an unresolved `AT_LINK`).
     */
    fun hasStackableWearableLayerOrder(
        link: InventoryItem,
        resolvedTarget: InventoryItem? = null,
    ): Boolean {
        if (link.assetType != ASSET_LINK) return false
        val target = resolvedTarget?.takeIf { it.assetType != ASSET_LINK }
        if (target != null) {
            val slot = resolveStackableClothingSlot(target) ?: return false
            return WearableLayerOrderCodec.parseForSlot(link.description, slot) != null
        }
        val unresolvedLink = resolvedTarget ?: link
        if (unresolvedLink.invType != INV_TYPE_WEARABLE) return false
        val flagCode = unresolvedLink.flags and 0xFF
        if (flagCode in 1..16) {
            val slot = WearableType.fromCode(flagCode)
                ?.takeIf { !it.isBodyPart }
                ?: return false
            return WearableLayerOrderCodec.parseForSlot(link.description, slot) != null
        }
        if (flagCode != 0) return false
        val parsed = WearableLayerOrderCodec.parse(link.description) ?: return false
        return parsed.wearableType.allowsMultipleLayers
    }

    /**
     * Resolve the description to store on the replacement link: preserves a valid stackable
     * `@<type_code><layer_index>` ordering token from [existingLink] only when [replacementTarget]
     * is a stackable clothing wearable matching the token's slot, otherwise falls back to
     * [replacementTarget]'s description.
     */
    fun resolveReplacementDescription(
        existingLink: InventoryItem,
        replacementTarget: InventoryItem,
    ): String {
        if (existingLink.assetType == ASSET_LINK) {
            val targetSlot = resolveStackableClothingSlot(replacementTarget)
            if (targetSlot != null && WearableLayerOrderCodec.parseForSlot(existingLink.description, targetSlot) != null) {
                return existingLink.description.trim()
            }
        }
        return replacementTarget.description
    }

    /**
     * Cycle-safe check returning true when [folderId] is a user-protected folder or lies inside
     * a user-protected ancestor folder's subtree.
     */
    internal fun isFolderInUserProtectedSubtree(
        state: InventoryState,
        folderId: UUID,
    ): Boolean {
        if (state.userProtectedFolderIds.isEmpty()) return false
        var cur: UUID? = folderId
        val visited = HashSet<UUID>()
        while (cur != null && visited.add(cur)) {
            if (state.isUserProtectedFolder(cur)) return true
            cur = state.folders[cur]?.parentId
        }
        return false
    }

    /** Build a human-readable breadcrumb path (`Folder / Subfolder`) for [folderId]. */
    fun folderBreadcrumb(state: InventoryState, folderId: UUID): String {
        val parts = ArrayList<String>()
        val visited = HashSet<UUID>()
        var cur: UUID? = folderId
        while (cur != null && visited.add(cur)) {
            val folder = state.folders[cur] ?: break
            if (cur == state.rootId && parts.isNotEmpty()) break
            val name = folder.name.ifBlank { "Inventory" }
            parts.add(name)
            cur = folder.parentId
        }
        if (parts.isEmpty()) return "Inventory"
        parts.reverse()
        return parts.joinToString(" / ")
    }

    private fun classifyBrokenLink(
        state: InventoryState,
        item: InventoryItem,
        isCrawlComplete: Boolean,
    ): BrokenLinkReason? = when (item.assetType) {
        ASSET_LINK_FOLDER -> {
            val targetFolderId = item.assetId
            when {
                targetFolderId == null || targetFolderId == ZERO_UUID -> BrokenLinkReason.NULL_OR_ZERO_TARGET
                targetFolderId in state.folders -> null
                isCrawlComplete -> BrokenLinkReason.TARGET_MISSING
                else -> null
            }
        }

        ASSET_LINK -> {
            val initialTarget = item.assetId
            if (initialTarget == null || initialTarget == ZERO_UUID) {
                return BrokenLinkReason.NULL_OR_ZERO_TARGET
            }
            if (initialTarget == item.id) {
                return BrokenLinkReason.SELF_OR_CYCLE
            }

            // Single-hop fast path: avoid HashSet allocation when the link targets a non-link item.
            val firstTarget = state.findItem(initialTarget)
            if (firstTarget == null) {
                return if (isCrawlComplete) BrokenLinkReason.TARGET_MISSING else null
            }
            if (firstTarget.assetType != ASSET_LINK) {
                return if (firstTarget.assetType == ASSET_LINK_FOLDER) {
                    classifyBrokenLink(state, firstTarget, isCrawlComplete)
                } else {
                    null
                }
            }

            var cur: InventoryItem = firstTarget
            val visited = HashSet<UUID>(4)
            val _ = visited.add(item.id)
            while (cur.assetType == ASSET_LINK) {
                if (!visited.add(cur.id)) {
                    return BrokenLinkReason.SELF_OR_CYCLE
                }
                val nextTargetId = cur.assetId
                if (nextTargetId == null || nextTargetId == ZERO_UUID) {
                    return BrokenLinkReason.NULL_OR_ZERO_TARGET
                }
                if (nextTargetId in visited) {
                    return BrokenLinkReason.SELF_OR_CYCLE
                }
                val next = state.findItem(nextTargetId)
                if (next == null) {
                    return if (isCrawlComplete) BrokenLinkReason.TARGET_MISSING else null
                }
                cur = next
            }

            if (cur.assetType == ASSET_LINK_FOLDER) {
                classifyBrokenLink(state, cur, isCrawlComplete)
            } else {
                null
            }
        }

        else -> null
    }
}

/**
 * Core coordinator for safe, batched, cancellable bulk link replacement and deletion backed by
 * [InventoryRepository.createLinksWithVersions] and [InventoryRepository.deleteItemsWithVersions].
 *
 * Safety rules (matching Firestorm `LLFloaterLinkReplace`):
 * 1. Always skips links inside Current Outfit Folder (`state.isItemInCurrentOutfit`), Trash
 *    (`state.isItemInTrash`), and Library.
 * 2. Creates replacement links in a folder BEFORE deleting the old links in that folder so a
 *    network failure never leaves an outfit empty.
 * 3. Checks coroutine cancellation between folder batch chunks and reports exact succeeded,
 *    skipped, and failed counts.
 */
class InventoryLinkManagerCoordinator(
    private val repository: InventoryRepository,
    private val onApplyCategoryVersions: (Map<String, Int>) -> Unit = {},
    private val maxFolderConcurrency: Int = DEFAULT_ASSET_BATCH_CONCURRENCY,
    private val canDeleteLink: (state: InventoryState, link: InventoryItem) -> Boolean = { _, _ -> true },
    private val canReplaceLink: (
        state: InventoryState,
        link: InventoryItem,
        replacementTarget: InventoryItem,
    ) -> Boolean = { state, link, _ -> canDeleteLink(state, link) },
) {
    init {
        require(maxFolderConcurrency >= 1) {
            "maxFolderConcurrency must be >= 1 (was $maxFolderConcurrency)"
        }
    }

    private companion object {
        const val TOTAL_AIS_DELETE_CONCURRENCY_BUDGET = 6
    }

    private val callbackLock = Any()

    private enum class FolderStepOutcome {
        COMPLETED,
        COMPLETED_WITHOUT_TRAILING_PROGRESS,
    }

    private data class LinkReplacementEntry(
        val link: InventoryItem,
        val replacementTarget: InventoryItem,
    )

    private class BulkOperationAccumulator {
        var succeededCount: Int = 0
        var failedCount: Int = 0
        val affectedFolderIds: LinkedHashSet<UUID> = LinkedHashSet()
        val errors: ArrayList<LinkBulkOperationError> = ArrayList()
    }

    private fun applyCategoryVersionsSynchronized(versions: Map<String, Int>) {
        if (versions.isEmpty()) return
        synchronized(callbackLock) {
            onApplyCategoryVersions(versions)
        }
    }

    private fun validateReplacementTarget(
        state: InventoryState,
        replacementTarget: InventoryItem,
    ): InventoryItem {
        val resolvedTarget = state.findItem(replacementTarget.id) ?: replacementTarget
        require(state.canCreateLinkTo(resolvedTarget)) {
            when {
                state.isLibraryItem(resolvedTarget) -> "Cannot create links to Library items."
                state.isItemInCurrentOutfit(resolvedTarget) -> "Cannot create a link from an item inside Current Outfit."
                state.isItemInTrash(resolvedTarget) -> "Restore \"${resolvedTarget.name}\" from Trash before creating a link."
                resolvedTarget.isLink -> "Replacement target cannot be another link."
                else -> "Replacement target \"${resolvedTarget.name}\" cannot be linked."
            }
        }
        return resolvedTarget
    }

    /**
     * Replace [links] across their parent folders with new links pointing to [replacementTarget].
     * Only `AT_LINK` (`ASSET_LINK`) item links are replaced; `AT_LINK_FOLDER` and other non-item
     * links are skipped and counted in [LinkBulkOperationResult.skippedCount].
     */
    suspend fun replaceLinks(
        state: InventoryState,
        links: List<InventoryItem>,
        replacementTarget: InventoryItem,
        onProgress: (LinkBulkProgress) -> Unit = {},
    ): LinkBulkOperationResult = replaceLinkBatches(
        state = state,
        batches = listOf(LinkReplacementBatch(links = links, replacementTarget = replacementTarget)),
        onProgress = onProgress,
    )

    /**
     * Coalesce multiple [LinkReplacementBatch] groups by destination folder and replace all
     * eligible `AT_LINK` (`ASSET_LINK`) item links with bounded folder parallelism.
     *
     * Every batch's [LinkReplacementBatch.replacementTarget] is validated before any mutation
     * starts. Links are deduplicated by [InventoryItem.id], grouped by `parentId`, and each unique
     * folder runs one `createLinksWithVersions` call followed by one `deleteFolderBatch` call so
     * create-before-delete safety is preserved per folder.
     */
    suspend fun replaceLinkBatches(
        state: InventoryState,
        batches: List<LinkReplacementBatch>,
        onProgress: (LinkBulkProgress) -> Unit = {},
    ): LinkBulkOperationResult {
        if (batches.isEmpty()) {
            return LinkBulkOperationResult(
                succeededCount = 0,
                skippedCount = 0,
                failedCount = 0,
                cancelled = false,
                affectedFolderIds = emptySet(),
            )
        }
        val resolvedTargetsById = HashMap<UUID, InventoryItem>(batches.size)
        for (batch in batches) {
            if (batch.replacementTarget.id !in resolvedTargetsById) {
                resolvedTargetsById[batch.replacementTarget.id] =
                    validateReplacementTarget(state, batch.replacementTarget)
            }
        }
        val entries = ArrayList<LinkReplacementEntry>(batches.sumOf { it.links.size })
        for (batch in batches) {
            val resolvedTarget = resolvedTargetsById[batch.replacementTarget.id]
                ?: (state.findItem(batch.replacementTarget.id) ?: batch.replacementTarget)
            for (link in batch.links) {
                entries += LinkReplacementEntry(link = link, replacementTarget = resolvedTarget)
            }
        }
        return runBulkByFolder(
            state = state,
            entries = entries,
            linkOf = LinkReplacementEntry::link,
            withResolvedLink = { entry, resolvedLink -> entry.copy(link = resolvedLink) },
            onProgress = onProgress,
            shouldSkip = { st, entry ->
                shouldSkipInReplace(st, entry.link) || !canReplaceLink(st, entry.link, entry.replacementTarget)
            },
        ) { folderId, folderName, folderEntries, maxDeleteConcurrency ->
            val requests = folderEntries.map { entry ->
                InventoryLinkScanner.buildReplacementLinkRequest(entry.link, entry.replacementTarget)
            }

            // Step 1: Create replacement links BEFORE deleting old links in this folder.
            val createdMask = BooleanArray(folderEntries.size)
            try {
                val createResult = repository.createLinksWithVersions(folderId.toString(), requests)
                applyCategoryVersionsSynchronized(createResult.updatedCategoryVersions)
                for (i in folderEntries.indices) {
                    val createdId = createResult.value.getOrNull(i)
                    // Over AIS, a valid distinct link UUID confirms creation; over UDP fallback,
                    // a non-throwing chunk succeeded even if the server didn't echo the ID synchronously.
                    createdMask[i] = !createResult.usedAisAt(i) ||
                        isValidCreatedAisLinkId(createdId, folderId, requests[i].targetId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PartialBatchCreateLinksException) {
                val partial = e.partialResult
                applyCategoryVersionsSynchronized(partial.updatedCategoryVersions)
                val limit = minOf(folderEntries.size, partial.value.size)
                for (i in 0 until limit) {
                    val createdId = partial.value[i]
                    createdMask[i] = !partial.usedAisAt(i) ||
                        isValidCreatedAisLinkId(createdId, folderId, requests[i].targetId)
                }
                errors += LinkBulkOperationError(
                    kind = LinkBulkFailureKind.PARTIAL_CREATE,
                    folderId = folderId,
                    folderName = folderName,
                    detail = e.firstError.message?.takeIf { it.isNotBlank() },
                )
            } catch (e: Exception) {
                failedCount += folderEntries.size
                errors += LinkBulkOperationError(
                    kind = LinkBulkFailureKind.CREATE_FAILED,
                    folderId = folderId,
                    folderName = folderName,
                    detail = e.message?.takeIf { it.isNotBlank() },
                )
                return@runBulkByFolder FolderStepOutcome.COMPLETED_WITHOUT_TRAILING_PROGRESS
            }

            val oldLinksToDelete = ArrayList<InventoryItem>(folderEntries.size)
            for (i in folderEntries.indices) {
                if (createdMask[i]) {
                    oldLinksToDelete += folderEntries[i].link
                } else {
                    failedCount++
                }
            }

            if (oldLinksToDelete.isEmpty()) {
                return@runBulkByFolder FolderStepOutcome.COMPLETED
            }

            val _ = affectedFolderIds.add(folderId)
            // Step 2: Delete only old links whose replacement link was created.
            deleteFolderBatch(
                folderId = folderId,
                folderName = folderName,
                linksToDelete = oldLinksToDelete,
                failureKind = LinkBulkFailureKind.REMOVE_OLD_FAILED,
                markFolderAffectedOnDelete = false,
                maxDeleteConcurrency = maxDeleteConcurrency,
            )
        }
    }

    private fun isValidCreatedAisLinkId(
        rawId: String?,
        folderId: UUID,
        targetId: String,
    ): Boolean {
        val trimmed = rawId?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        val parsed = runCatching { UUID.fromString(trimmed) }.getOrNull() ?: return false
        return parsed != Messages.NULL_UUID &&
            parsed != folderId &&
            !trimmed.equals(targetId, ignoreCase = true)
    }

    /**
     * Delete [links] in batches grouped by parent folder, skipping Current Outfit Folder, Trash,
     * and Library.
     */
    suspend fun deleteLinks(
        state: InventoryState,
        links: List<InventoryItem>,
        onProgress: (LinkBulkProgress) -> Unit = {},
    ): LinkBulkOperationResult = runBulkByFolder(
        state = state,
        entries = links,
        linkOf = { it },
        withResolvedLink = { _, resolvedLink -> resolvedLink },
        onProgress = onProgress,
        shouldSkip = { st, link -> shouldSkipInBulk(st, link) || !canDeleteLink(st, link) },
    ) { folderId, folderName, folderLinks, maxDeleteConcurrency ->
        deleteFolderBatch(
            folderId = folderId,
            folderName = folderName,
            linksToDelete = folderLinks,
            failureKind = LinkBulkFailureKind.DELETE_FAILED,
            markFolderAffectedOnDelete = true,
            maxDeleteConcurrency = maxDeleteConcurrency,
        )
    }

    private suspend fun <T> runBulkByFolder(
        state: InventoryState,
        entries: List<T>,
        linkOf: (T) -> InventoryItem,
        withResolvedLink: (T, InventoryItem) -> T,
        onProgress: (LinkBulkProgress) -> Unit,
        shouldSkip: (InventoryState, T) -> Boolean,
        processFolder: suspend BulkOperationAccumulator.(
            folderId: UUID,
            folderName: String?,
            folderEntries: List<T>,
            maxDeleteConcurrency: Int,
        ) -> FolderStepOutcome,
    ): LinkBulkOperationResult {
        var skippedCount = 0
        val mutableEntries = ArrayList<T>(entries.size)
        val seenIds = HashSet<UUID>()
        for (entry in entries) {
            val rawLink = linkOf(entry)
            if (!seenIds.add(rawLink.id)) continue
            val resolvedLink = state.findItem(rawLink.id) ?: rawLink
            val resolvedEntry = if (resolvedLink === rawLink) entry else withResolvedLink(entry, resolvedLink)
            if (shouldSkip(state, resolvedEntry)) {
                skippedCount++
            } else {
                mutableEntries += resolvedEntry
            }
        }

        if (mutableEntries.isEmpty()) {
            return LinkBulkOperationResult(
                succeededCount = 0,
                skippedCount = skippedCount,
                failedCount = 0,
                cancelled = false,
                affectedFolderIds = emptySet(),
            )
        }

        val folderEntries = mutableEntries.groupBy { linkOf(it).parentId }.entries.toList()
        val totalFolders = folderEntries.size
        val effectiveFolderConcurrency = minOf(maxFolderConcurrency, totalFolders).coerceAtLeast(1)
        val perFolderDeleteConcurrency = (TOTAL_AIS_DELETE_CONCURRENCY_BUDGET / effectiveFolderConcurrency)
            .coerceAtLeast(1)
        val folderResults = AtomicReferenceArray<BulkOperationAccumulator>(totalFolders)
        val progressLock = Any()
        var completedFolders = 0
        var liveSucceededCount = 0
        var liveFailedCount = 0
        var cancelled = false

        try {
            val _ = mapBoundedParallel(
                items = folderEntries,
                maxConcurrency = effectiveFolderConcurrency,
            ) { folderIndex, (folderId, itemsInFolder) ->
                if (!currentCoroutineContext().isActive) {
                    throw CancellationException("Bulk link operation cancelled")
                }
                val folderName = state.folders[folderId]?.name?.ifBlank { null }
                synchronized(progressLock) {
                    onProgress(
                        LinkBulkProgress(
                            completedFolders = completedFolders,
                            totalFolders = totalFolders,
                            succeededCount = liveSucceededCount,
                            skippedCount = skippedCount,
                            failedCount = liveFailedCount,
                            currentFolderName = folderName,
                        ),
                    )
                }

                val folderAccumulator = BulkOperationAccumulator()
                folderResults.set(folderIndex, folderAccumulator)
                val outcome = folderAccumulator.processFolder(
                    folderId,
                    folderName,
                    itemsInFolder,
                    perFolderDeleteConcurrency,
                )

                synchronized(progressLock) {
                    liveSucceededCount += folderAccumulator.succeededCount
                    liveFailedCount += folderAccumulator.failedCount
                    completedFolders++
                    if (outcome == FolderStepOutcome.COMPLETED) {
                        onProgress(
                            LinkBulkProgress(
                                completedFolders = completedFolders,
                                totalFolders = totalFolders,
                                succeededCount = liveSucceededCount,
                                skippedCount = skippedCount,
                                failedCount = liveFailedCount,
                                currentFolderName = folderName,
                            ),
                        )
                    }
                }
            }
        } catch (_: CancellationException) {
            cancelled = true
        }

        var succeededCount = 0
        var failedCount = 0
        val affectedFolderIds = LinkedHashSet<UUID>()
        val errors = ArrayList<LinkBulkOperationError>()
        for (i in 0 until totalFolders) {
            val folderAccumulator = folderResults.get(i) ?: continue
            succeededCount += folderAccumulator.succeededCount
            failedCount += folderAccumulator.failedCount
            val _ = affectedFolderIds.addAll(folderAccumulator.affectedFolderIds)
            val _ = errors.addAll(folderAccumulator.errors)
        }

        return LinkBulkOperationResult(
            succeededCount = succeededCount,
            skippedCount = skippedCount,
            failedCount = failedCount,
            cancelled = cancelled,
            affectedFolderIds = affectedFolderIds,
            errors = errors,
        )
    }

    private suspend fun BulkOperationAccumulator.deleteFolderBatch(
        folderId: UUID,
        folderName: String?,
        linksToDelete: List<InventoryItem>,
        failureKind: LinkBulkFailureKind,
        markFolderAffectedOnDelete: Boolean,
        maxDeleteConcurrency: Int,
    ): FolderStepOutcome {
        val deleteIds = linksToDelete.map { it.id.toString() }
        try {
            val deleteResult = repository.deleteItemsWithVersions(
                itemIds = deleteIds,
                maxConcurrency = maxDeleteConcurrency,
                parentFolderId = folderId.toString(),
            )
            applyCategoryVersionsSynchronized(deleteResult.updatedCategoryVersions)
            var anyDeleted = false
            for (i in linksToDelete.indices) {
                if (deleteResult.value.getOrNull(i) == true) {
                    succeededCount++
                    anyDeleted = true
                } else {
                    failedCount++
                }
            }
            if (markFolderAffectedOnDelete && anyDeleted) {
                val _ = affectedFolderIds.add(folderId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: PartialBatchDeleteException) {
            val partial = e.partialResult
            applyCategoryVersionsSynchronized(partial.updatedCategoryVersions)
            var anyDeleted = false
            for (i in linksToDelete.indices) {
                if (partial.value.getOrNull(i) == true) {
                    succeededCount++
                    anyDeleted = true
                } else {
                    failedCount++
                }
            }
            if (markFolderAffectedOnDelete && anyDeleted) {
                val _ = affectedFolderIds.add(folderId)
            }
            errors += LinkBulkOperationError(
                kind = LinkBulkFailureKind.PARTIAL_DELETE,
                folderId = folderId,
                folderName = folderName,
                detail = e.firstError.message?.takeIf { it.isNotBlank() },
            )
        } catch (e: Exception) {
            failedCount += linksToDelete.size
            errors += LinkBulkOperationError(
                kind = failureKind,
                folderId = folderId,
                folderName = folderName,
                detail = e.message?.takeIf { it.isNotBlank() },
            )
        }
        return FolderStepOutcome.COMPLETED
    }

    private fun shouldSkipInReplace(state: InventoryState, link: InventoryItem): Boolean = link.assetType != InventoryLinkScanner.ASSET_LINK || shouldSkipInBulk(state, link)

    private fun shouldSkipInBulk(state: InventoryState, link: InventoryItem): Boolean = !link.isLink ||
        state.isItemInCurrentOutfit(link) ||
        state.isItemInTrash(link) ||
        state.isLibraryItem(link) ||
        state.isLibraryFolder(link.parentId) ||
        InventoryLinkScanner.isFolderInUserProtectedSubtree(state, link.parentId)
}
