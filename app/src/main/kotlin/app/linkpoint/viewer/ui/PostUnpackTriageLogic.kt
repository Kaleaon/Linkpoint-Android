package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.CancellationException
import java.util.UUID

/** Deterministic triage category for items unpacked from a Second Life box. */
internal enum class UnpackTriageCategory {
    WEARABLE,
    ATTACHMENT,
    HUD,
    DEMO_OR_ALT_SIZE,
    LANDMARK,
    NOTECARD,
    SCRIPT,
    OTHER,
}

/** Classified unpacked inventory item with explicit no-copy protection metadata. */
internal data class PostUnpackClassifiedItem(
    val item: InventoryItem,
    val category: UnpackTriageCategory,
    val isNoCopy: Boolean,
    val suggestedForTrash: Boolean,
)

/** Grouped items for a single [UnpackTriageCategory] in the triage sheet. */
internal data class PostUnpackTriageGroup(
    val category: UnpackTriageCategory,
    val items: List<PostUnpackClassifiedItem>,
)

/** Complete triage plan for a newly unpacked folder. */
internal data class PostUnpackTriagePlan(
    val folder: InventoryFolder,
    val groups: List<PostUnpackTriageGroup>,
    val sourceBox: InventoryItem?,
    val sourceBoxIsNoCopy: Boolean,
    val suggestedWardrobeFolders: List<InventoryFolder>,
    val defaultTrashItemIds: Set<UUID>,
    val defaultTrashSourceBox: Boolean,
)

/** Outcome of executing a reversible post-unpack triage or try-on folder batch. */
internal data class TriageBatchExecutionResult(
    val movedFolderCount: Int = 0,
    val trashedCount: Int = 0,
    val failedCount: Int = 0,
    val failureDetails: List<String> = emptyList(),
    val recordedUndoCommand: InventoryUndoCommand? = null,
    val folderMoveFailed: Boolean = false,
    val scopeChanged: Boolean = false,
) {
    val hasChanges: Boolean
        get() = movedFolderCount > 0 || trashedCount > 0
}

internal object PostUnpackTriageLogic {
    private const val AT_LANDMARK = 3
    private const val AT_CLOTHING = 5
    private const val AT_OBJECT = 6
    private const val AT_NOTECARD = 7
    private const val AT_LSL_TEXT = 10
    private const val AT_LSL_BYTECODE = 11
    private const val AT_BODYPART = 13
    private const val AT_MESH = 49

    /** Top-level Second Life wardrobe system folder `typeDefault` codes in display order. */
    private val WARDROBE_SYSTEM_FOLDER_TYPES = listOf(
        5, // Clothing
        13, // Body Parts
        6, // Objects
    )

    private val CLUTTER_CATEGORIES = setOf(
        UnpackTriageCategory.LANDMARK,
        UnpackTriageCategory.NOTECARD,
        UnpackTriageCategory.SCRIPT,
    )

    private val HUD_REGEX = Regex(
        pattern = """\b(hud|applier|unpacker|color\s*picker|texture\s*changer|fatpack\s*hud|style\s*hud|alpha\s*hud)\b""",
        option = RegexOption.IGNORE_CASE,
    )

    private val DEMO_OR_ALT_SIZE_REGEX = Regex(
        pattern = """\b(demo|trial|sample|xxs|xs|small|medium|large|xl|xxl|xxxl|size\s*(xxs|xs|s|m|l|xl|xxl|\d+)|maitreya|lara|larax|legacy|reborn|ebody|kupra|belleza|freya|isis|venus|slink|hourglass|physique|gianni|jake|geralt|kario|kalhene|erika|genx|prima|petite|perky|curvy|fitmesh|classic\s*size|standard\s*sizing)\b|(?:\s[-–—]\s|\(|\[)(s|m|l)(?:\)|\]|$)""",
        option = RegexOption.IGNORE_CASE,
    )

    private val GROUP_DISPLAY_ORDER = listOf(
        UnpackTriageCategory.WEARABLE,
        UnpackTriageCategory.ATTACHMENT,
        UnpackTriageCategory.HUD,
        UnpackTriageCategory.DEMO_OR_ALT_SIZE,
        UnpackTriageCategory.LANDMARK,
        UnpackTriageCategory.NOTECARD,
        UnpackTriageCategory.SCRIPT,
        UnpackTriageCategory.OTHER,
    )

    /**
     * Deterministically classifies an unpacked inventory item by asset type and item name.
     *
     * Priority order:
     * 1. Landmarks (3), Notecards (7), Scripts (10/11) always classify by asset type.
     * 2. Objects (6) and Mesh (49) check HUD keywords first, then demo/alternate-size tokens,
     *    otherwise default to [UnpackTriageCategory.ATTACHMENT].
     * 3. Clothing (5) and Body Parts (13) check demo/alternate-size tokens, otherwise
     *    default to [UnpackTriageCategory.WEARABLE].
     * 4. All other asset types classify as [UnpackTriageCategory.OTHER].
     */
    fun classifyUnpackedItem(item: InventoryItem): UnpackTriageCategory {
        val name = item.name.trim()
        return when (item.assetType) {
            AT_LANDMARK -> UnpackTriageCategory.LANDMARK

            AT_NOTECARD -> UnpackTriageCategory.NOTECARD

            AT_LSL_TEXT, AT_LSL_BYTECODE -> UnpackTriageCategory.SCRIPT

            AT_OBJECT, AT_MESH -> when {
                HUD_REGEX.containsMatchIn(name) -> UnpackTriageCategory.HUD
                DEMO_OR_ALT_SIZE_REGEX.containsMatchIn(name) -> UnpackTriageCategory.DEMO_OR_ALT_SIZE
                else -> UnpackTriageCategory.ATTACHMENT
            }

            AT_CLOTHING, AT_BODYPART -> when {
                DEMO_OR_ALT_SIZE_REGEX.containsMatchIn(name) -> UnpackTriageCategory.DEMO_OR_ALT_SIZE
                else -> UnpackTriageCategory.WEARABLE
            }

            else -> UnpackTriageCategory.OTHER
        }
    }

    /**
     * Builds the initial triage plan for [folderId] with deterministic grouping and strict no-copy
     * guards: no-copy items and no-copy spent boxes are NEVER pre-selected for trashing.
     */
    fun buildTriagePlan(
        inv: InventoryState,
        folderId: UUID,
        sourceBoxItemId: UUID? = null,
    ): PostUnpackTriagePlan? {
        val folder = inv.folders[folderId] ?: return null
        val rawItems = inv.items[folderId].orEmpty()
        val classified = rawItems.map { raw ->
            val resolved = inv.resolveItem(raw)
            val category = classifyUnpackedItem(resolved)
            val isNoCopy = !resolved.canOwnerCopy
            val suggestedForTrash = !isNoCopy && category in CLUTTER_CATEGORIES
            PostUnpackClassifiedItem(
                item = raw,
                category = category,
                isNoCopy = isNoCopy,
                suggestedForTrash = suggestedForTrash,
            )
        }
        val byCategory = classified.groupBy { it.category }
        val groups = GROUP_DISPLAY_ORDER.mapNotNull { category ->
            val entries = byCategory[category].orEmpty()
            if (entries.isEmpty()) {
                null
            } else {
                PostUnpackTriageGroup(
                    category = category,
                    items = entries.sortedBy { it.item.name.lowercase() },
                )
            }
        }
        val sourceBox = sourceBoxItemId
            ?.let { inv.findItem(it) }
            ?.takeIf { !inv.isItemInTrash(it) && !inv.isLibraryItem(it) }
        val resolvedSourceBox = sourceBox?.let { inv.resolveItem(it) }
        val sourceBoxIsNoCopy = resolvedSourceBox != null && !resolvedSourceBox.canOwnerCopy
        val defaultTrashSourceBox = resolvedSourceBox != null && resolvedSourceBox.canOwnerCopy
        val defaultTrashItemIds = classified
            .asSequence()
            .filter { it.suggestedForTrash && !it.isNoCopy }
            .map { it.item.id }
            .toSet()

        return PostUnpackTriagePlan(
            folder = folder,
            groups = groups,
            sourceBox = sourceBox,
            sourceBoxIsNoCopy = sourceBoxIsNoCopy,
            suggestedWardrobeFolders = resolveSuggestedWardrobeFolders(inv, setOf(folderId)),
            defaultTrashItemIds = defaultTrashItemIds,
            defaultTrashSourceBox = defaultTrashSourceBox,
        )
    }

    /**
     * Resolves top-level personal wardrobe folders (Clothing, Body Parts, Objects) that are valid
     * move destinations for [movingFolderIds].
     */
    fun resolveSuggestedWardrobeFolders(
        inv: InventoryState,
        movingFolderIds: Set<UUID> = emptySet(),
    ): List<InventoryFolder> = WARDROBE_SYSTEM_FOLDER_TYPES.mapNotNull { typeDefault ->
        val id = inv.personalSystemFolderId(typeDefault) ?: return@mapNotNull null
        val folder = inv.folders[id] ?: return@mapNotNull null
        val validForAll = movingFolderIds.all { movingId ->
            inv.isValidDestinationFolder(
                destinationFolderId = id,
                movingFolderId = movingId,
                allowTrash = false,
            )
        }
        if (validForAll) folder else null
    }

    /**
     * Returns all eligible move destination folders for moving one or more [movingFolderIds],
     * placing suggested top-level wardrobe folders (Clothing, Body Parts, Objects) first.
     */
    fun eligibleWardrobeMoveTargets(
        inv: InventoryState,
        movingFolderIds: Collection<UUID>,
    ): List<InventoryFolder> {
        val movingSet = movingFolderIds.toSet()
        val suggestedIds = resolveSuggestedWardrobeFolders(inv, movingSet).map { it.id }
        val suggestedRank = suggestedIds.withIndex().associate { (index, id) -> id to index }
        return inv.folders.values
            .filter { candidate ->
                movingSet.all { movingId ->
                    inv.isValidDestinationFolder(
                        destinationFolderId = candidate.id,
                        movingFolderId = movingId,
                        allowTrash = false,
                    )
                }
            }.sortedWith(
                compareBy<InventoryFolder> { suggestedRank[it.id] ?: Int.MAX_VALUE }
                    .thenBy { if (it.id == inv.rootId) 0 else 1 }
                    .thenBy { inv.folderBreadcrumb(it.id).lowercase() },
            )
    }

    /**
     * Executes a reversible post-unpack triage batch: moves selected clutter items (and optional
     * spent box) to Trash and/or moves the unpacked folder [folderId] to [destinationFolderId].
     *
     * Never permanently purges items or folders. Records a single [InventoryUndoCommand] (`Move`,
     * `Trash`, or [InventoryUndoCommand.Batch]) onto [undoCoordinator] so the entire triage batch
     * rolls back in one tap.
     */
    suspend fun executePostUnpackTriageBatch(
        inv: InventoryState,
        folderId: UUID,
        destinationFolderId: UUID?,
        trashItemIds: Collection<UUID>,
        executor: InventoryUndoExecutor,
        undoCoordinator: InventoryUndoCoordinator,
    ): TriageBatchExecutionResult {
        val scopeGeneration = undoCoordinator.state.value.scopeGeneration
        val subCommands = ArrayList<InventoryUndoCommand>()
        var folderMoveFailed = false
        var movedFolders = 0
        var trashedCount = 0
        var failedCount = 0
        val errors = ArrayList<String>()

        // 1. Move selected clutter items / spent box to Trash (reversible, never permanent purge).
        val validTrashItems = trashItemIds
            .distinct()
            .mapNotNull { inv.findItem(it) }
            .filter { !inv.isItemInTrash(it) && !inv.isLibraryItem(it) }

        if (validTrashItems.size == 1) {
            val single = validTrashItems.first()
            executor.trashItem(single.id)
            trashedCount = 1
            subCommands.add(
                InventoryUndoCommand.Trash(
                    entries = listOf(
                        InventoryUndoCommand.TrashedEntry(
                            id = single.id,
                            isFolder = false,
                            name = single.name,
                            previousParentId = single.parentId,
                        ),
                    ),
                ),
            )
        } else if (validTrashItems.size > 1) {
            val bulk = executor.trashBulk(
                folderIds = emptyList(),
                itemIds = validTrashItems.map { it.id },
            )
            trashedCount += bulk.succeeded
            failedCount += bulk.failed
            errors.addAll(bulk.errors)
            val failedSet = bulk.failedIds
            val succeededEntries = validTrashItems
                .filter { it.id !in failedSet }
                .take(bulk.succeeded)
                .map { item ->
                    InventoryUndoCommand.TrashedEntry(
                        id = item.id,
                        isFolder = false,
                        name = item.name,
                        previousParentId = item.parentId,
                    )
                }
            if (succeededEntries.isNotEmpty()) {
                subCommands.add(InventoryUndoCommand.Trash(entries = succeededEntries))
            }
        }

        fun recordConfirmedChanges(): InventoryUndoCommand? {
            val command = when (subCommands.size) {
                0 -> null
                1 -> subCommands.first()
                else -> InventoryUndoCommand.Batch(commands = subCommands.toList())
            }
            return command?.takeIf { undoCoordinator.recordIfCurrent(it, scopeGeneration) }
        }

        // A disconnect or grid/account switch must not dispatch the remaining operation or
        // register the previous account's Trash actions in the next account's undo history.
        if (undoCoordinator.state.value.scopeGeneration != scopeGeneration) {
            return TriageBatchExecutionResult(scopeChanged = true)
        }

        // 2. Move the unpacked folder to the chosen destination wardrobe folder (if changed).
        val folder = inv.folders[folderId]
        val prevParentId = folder?.parentId
        if (folder != null &&
            destinationFolderId != null &&
            prevParentId != null &&
            destinationFolderId != prevParentId &&
            !folder.isProtectedDefault &&
            !inv.isLibraryFolder(folderId) &&
            inv.isValidDestinationFolder(
                destinationFolderId = destinationFolderId,
                movingFolderId = folderId,
                allowTrash = false,
            )
        ) {
            val destName = inv.folders[destinationFolderId]?.name.orEmpty()
            try {
                executor.moveFolder(folderId, destinationFolderId)
                movedFolders = 1
                subCommands.add(
                    InventoryUndoCommand.Move(
                        entries = listOf(
                            InventoryUndoCommand.MovedEntry(
                                id = folder.id,
                                isFolder = true,
                                name = folder.name,
                                previousParentId = prevParentId,
                            ),
                        ),
                        destinationFolderId = destinationFolderId,
                        destinationName = destName,
                    ),
                )
            } catch (e: CancellationException) {
                // The previous Trash operation already returned successfully. Keep its undo
                // in the original scope even if the later folder move is cancelled.
                val _ = recordConfirmedChanges()
                throw e
            } catch (_: Exception) {
                // Do not claim an unsuccessful/unconfirmed folder move, but do retain
                // confirmed Trash operations and surface the failure to the user.
                failedCount++
                folderMoveFailed = true
            }
        }

        val recorded = recordConfirmedChanges()
        if (undoCoordinator.state.value.scopeGeneration != scopeGeneration) {
            return TriageBatchExecutionResult(scopeChanged = true)
        }
        return TriageBatchExecutionResult(
            movedFolderCount = movedFolders,
            trashedCount = trashedCount,
            failedCount = failedCount,
            failureDetails = errors.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            recordedUndoCommand = recorded,
            folderMoveFailed = folderMoveFailed,
        )
    }

    /**
     * Moves all eligible [folderIds] (e.g. `TryOnSessionState.triedFolderIds`) to
     * [destinationFolderId] and records a single reversible [InventoryUndoCommand.Move].
     */
    suspend fun executeTryOnFolderMoveBatch(
        inv: InventoryState,
        folderIds: Collection<UUID>,
        destinationFolderId: UUID,
        executor: InventoryUndoExecutor,
        undoCoordinator: InventoryUndoCoordinator,
    ): TriageBatchExecutionResult {
        val eligible = folderIds
            .distinct()
            .mapNotNull { inv.folders[it] }
            .filter { folder ->
                val prevParent = folder.parentId
                prevParent != null &&
                    prevParent != destinationFolderId &&
                    !folder.isProtectedDefault &&
                    !inv.isLibraryFolder(folder.id) &&
                    !inv.isCurrentOutfitFolder(folder.id) &&
                    !inv.isFolderInTrash(folder.id) &&
                    inv.isValidDestinationFolder(
                        destinationFolderId = destinationFolderId,
                        movingFolderId = folder.id,
                        allowTrash = false,
                    )
            }
        if (eligible.isEmpty()) return TriageBatchExecutionResult()
        val destName = inv.folders[destinationFolderId]?.name.orEmpty()

        return if (eligible.size == 1) {
            val single = eligible.first()
            val prevParent = single.parentId ?: return TriageBatchExecutionResult()
            executor.moveFolder(single.id, destinationFolderId)
            val command = InventoryUndoCommand.Move(
                entries = listOf(
                    InventoryUndoCommand.MovedEntry(
                        id = single.id,
                        isFolder = true,
                        name = single.name,
                        previousParentId = prevParent,
                    ),
                ),
                destinationFolderId = destinationFolderId,
                destinationName = destName,
            )
            undoCoordinator.record(command)
            TriageBatchExecutionResult(movedFolderCount = 1, recordedUndoCommand = command)
        } else {
            val bulk = executor.moveBulk(
                folderIds = eligible.map { it.id },
                itemIds = emptyList(),
                destinationFolderId = destinationFolderId,
            )
            val failedSet = bulk.failedIds
            val succeededEntries = eligible
                .filter { it.id !in failedSet }
                .take(bulk.succeeded)
                .mapNotNull { folder ->
                    val prevParent = folder.parentId ?: return@mapNotNull null
                    InventoryUndoCommand.MovedEntry(
                        id = folder.id,
                        isFolder = true,
                        name = folder.name,
                        previousParentId = prevParent,
                    )
                }
            val command = if (succeededEntries.isNotEmpty()) {
                InventoryUndoCommand.Move(
                    entries = succeededEntries,
                    destinationFolderId = destinationFolderId,
                    destinationName = destName,
                ).also(undoCoordinator::record)
            } else {
                null
            }
            TriageBatchExecutionResult(
                movedFolderCount = bulk.succeeded,
                failedCount = bulk.failed,
                failureDetails = bulk.errors.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                recordedUndoCommand = command,
            )
        }
    }

    /**
     * Moves all eligible rejected demo [folderIds] to Trash (never permanently purges) and
     * records a single reversible [InventoryUndoCommand.Trash] onto [undoCoordinator].
     */
    suspend fun executeTryOnFolderTrashBatch(
        inv: InventoryState,
        folderIds: Collection<UUID>,
        executor: InventoryUndoExecutor,
        undoCoordinator: InventoryUndoCoordinator,
    ): TriageBatchExecutionResult {
        val eligible = folderIds
            .distinct()
            .mapNotNull { inv.folders[it] }
            .filter { folder ->
                folder.parentId != null &&
                    !folder.isProtectedDefault &&
                    !inv.isLibraryFolder(folder.id) &&
                    !inv.isCurrentOutfitFolder(folder.id) &&
                    !inv.isFolderInTrash(folder.id)
            }
        if (eligible.isEmpty()) return TriageBatchExecutionResult()

        return if (eligible.size == 1) {
            val single = eligible.first()
            val prevParent = single.parentId ?: return TriageBatchExecutionResult()
            executor.trashFolder(single.id)
            val command = InventoryUndoCommand.Trash(
                entries = listOf(
                    InventoryUndoCommand.TrashedEntry(
                        id = single.id,
                        isFolder = true,
                        name = single.name,
                        previousParentId = prevParent,
                    ),
                ),
            )
            undoCoordinator.record(command)
            TriageBatchExecutionResult(trashedCount = 1, recordedUndoCommand = command)
        } else {
            val bulk = executor.trashBulk(
                folderIds = eligible.map { it.id },
                itemIds = emptyList(),
            )
            val failedSet = bulk.failedIds
            val succeededEntries = eligible
                .filter { it.id !in failedSet }
                .take(bulk.succeeded)
                .mapNotNull { folder ->
                    val prevParent = folder.parentId ?: return@mapNotNull null
                    InventoryUndoCommand.TrashedEntry(
                        id = folder.id,
                        isFolder = true,
                        name = folder.name,
                        previousParentId = prevParent,
                    )
                }
            val command = if (succeededEntries.isNotEmpty()) {
                InventoryUndoCommand.Trash(entries = succeededEntries).also(undoCoordinator::record)
            } else {
                null
            }
            TriageBatchExecutionResult(
                trashedCount = bulk.succeeded,
                failedCount = bulk.failed,
                failureDetails = bulk.errors.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                recordedUndoCommand = command,
            )
        }
    }
}
