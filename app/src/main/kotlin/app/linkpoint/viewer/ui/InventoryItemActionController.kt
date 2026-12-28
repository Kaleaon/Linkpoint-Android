package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.viewer.ViewerHost
import java.util.UUID

/**
 * Unified eligibility snapshot for single-item inventory actions shared across the tablet
 * [InventoryDetailInspector] and main inventory action flows ([InventoryActionBottomSheet],
 * [InventoryContextualActionSheetHost], [InventoryModalsHost]).
 */
@Immutable
internal data class InventoryItemActionEligibility(
    val capabilities: InventoryActionCapabilities,
    val isInventoryLockedByRlva: Boolean,
    val isInTrashOrTargetInTrash: Boolean,
    val isActivelyWorn: Boolean,
    val isWearableOrAttachable: Boolean,
    val isWearEligible: Boolean,
    val isRezEligible: Boolean,
    val isRenameEligible: Boolean,
    val isTrashEligible: Boolean,
    val canWear: Boolean,
    val canRez: Boolean,
    val canRename: Boolean,
    val canTrash: Boolean,
    val rlvaAllowsViewNote: Boolean = true,
    val rlvaAllowsViewScript: Boolean = true,
)

internal sealed class InventoryItemRenameResult {
    data class Renamed(
        val itemId: UUID,
        val previousName: String,
        val newName: String,
        val undoCommand: InventoryUndoCommand.Rename?,
    ) : InventoryItemRenameResult()

    data class Blocked(
        val reason: String,
    ) : InventoryItemRenameResult()
}

internal sealed class InventoryItemTrashResult {
    data class Trashed(
        val itemId: UUID,
        val priorParentId: UUID,
        val undoCommand: InventoryUndoCommand.Trash,
    ) : InventoryItemTrashResult()

    data class Blocked(
        val reason: String,
    ) : InventoryItemTrashResult()
}

/**
 * Execution and state gateway for [InventoryItemActionController], allowing pure-Kotlin unit
 * testing without a live grid session or Compose composition.
 */
internal interface InventoryItemActionGateway {
    fun currentInventory(): InventoryState

    fun currentWornWearables(): Map<WearableType, List<WornWearable>>

    fun currentWornAttachmentIds(): Set<UUID>

    fun isConnected(): Boolean

    fun isOutfitMutationBusy(): Boolean

    fun isInventoryLockedByRlva(): Boolean

    fun rlvaAllowsRez(): Boolean

    fun rlvaAllowsShare(): Boolean

    fun rlvaAllowsViewNote(): Boolean = true

    fun rlvaAllowsViewScript(): Boolean = true

    fun isSecondLifeGrid(): Boolean

    fun allowNoCopyRestoreToWorld(): Boolean

    fun wearItemResult(item: InventoryItem, replace: Boolean): OutfitActionResult

    fun rezInventoryItemResult(item: InventoryItem): OutfitActionResult

    suspend fun renameItem(itemId: UUID, newName: String)

    suspend fun trashItem(itemId: UUID)

    fun pruneClipboardOnItemDeleted(itemId: UUID)

    fun pruneClipboardOnItemDeleted(itemId: UUID, preDeleteState: InventoryState?) {
        pruneClipboardOnItemDeleted(itemId)
    }

    fun undoExecutor(): InventoryUndoExecutor
}

internal class ViewerHostInventoryItemActionGateway(
    private val host: ViewerHost,
) : InventoryItemActionGateway {
    private val sessionUndoExecutor = ViewerSessionInventoryUndoExecutor(host.session)

    override fun currentInventory(): InventoryState = host.session.inventory.value

    override fun currentWornWearables(): Map<WearableType, List<WornWearable>> = host.session.wornWearables.value

    override fun currentWornAttachmentIds(): Set<UUID> = host.session.wornAttachmentIds.value

    override fun isConnected(): Boolean = host.session.state.value == ConnectionState.CONNECTED

    override fun isOutfitMutationBusy(): Boolean = InventoryActionLogic.isOutfitMutationBusy(
        isSessionOutfitMutationBusy = host.session.isOutfitMutationBusy.value,
        activeOutfitOperationFolderId = host.session.activeOutfitOperationFolderId.value,
    )

    override fun isInventoryLockedByRlva(): Boolean = host.rlvaEnabled.value && !host.session.rlva.canOpenInventory()

    override fun rlvaAllowsRez(): Boolean = !host.rlvaEnabled.value || host.session.rlva.canRez()

    override fun rlvaAllowsShare(): Boolean = !host.rlvaEnabled.value || host.session.rlva.canShareWithAnyResident()

    override fun rlvaAllowsViewNote(): Boolean = !host.rlvaEnabled.value || host.session.rlva.canViewNote()

    override fun rlvaAllowsViewScript(): Boolean = !host.rlvaEnabled.value || host.session.rlva.canViewScript()

    override fun isSecondLifeGrid(): Boolean {
        val platform = host.session.gridCapabilityProfile.value.platform
        return platform != GridPlatform.OPENSIM && platform != GridPlatform.LOCAL
    }

    override fun allowNoCopyRestoreToWorld(): Boolean = host.session.allowNoCopyRezRestoreToWorld

    override fun wearItemResult(item: InventoryItem, replace: Boolean): OutfitActionResult = host.session.wearItemResult(item, replace = replace)

    override fun rezInventoryItemResult(item: InventoryItem): OutfitActionResult = host.session.rezInventoryItemResult(item)

    override suspend fun renameItem(itemId: UUID, newName: String) {
        host.session.renameInventoryItemAsync(itemId, newName)
    }

    override suspend fun trashItem(itemId: UUID) {
        host.session.trashInventoryItemAsync(itemId)
    }

    override fun pruneClipboardOnItemDeleted(itemId: UUID) {
        pruneClipboardOnItemDeleted(itemId, preDeleteState = null)
    }

    override fun pruneClipboardOnItemDeleted(itemId: UUID, preDeleteState: InventoryState?) {
        host.inventoryClipboard.value = InventoryClipboardPolicy.pruneOnItemsDeleted(
            host.inventoryClipboard.value,
            listOf(itemId),
            state = preDeleteState,
        )
    }

    override fun undoExecutor(): InventoryUndoExecutor = sessionUndoExecutor
}

/**
 * Shared item-action controller independent of [InventoryScreen] composition lifecycle.
 *
 * Enforces RLVa `@showinv=n` and `@rez=n` guards, [InventoryActionLogic.capabilitiesFor] rules
 * (Library read-only, Trash and target-in-Trash exclusion, Current Outfit protection), active worn
 * item protections, wearable/rezzable asset-type checks, clipboard pruning, and reversible undo
 * recording via [InventoryUndoCoordinator].
 */
@Stable
internal class InventoryItemActionController(
    private val gateway: InventoryItemActionGateway,
    private val undoCoordinator: InventoryUndoCoordinator,
) {
    fun evaluate(
        item: InventoryItem,
        isBusy: Boolean = false,
        state: InventoryState = gateway.currentInventory(),
        wornWearables: Map<WearableType, List<WornWearable>> = gateway.currentWornWearables(),
        wornAttachmentIds: Set<UUID> = gateway.currentWornAttachmentIds(),
        isConnected: Boolean = gateway.isConnected(),
        isOutfitMutationBusy: Boolean = gateway.isOutfitMutationBusy(),
        isInventoryLockedByRlva: Boolean = gateway.isInventoryLockedByRlva(),
        rlvaAllowsRez: Boolean = gateway.rlvaAllowsRez(),
        rlvaAllowsShare: Boolean = gateway.rlvaAllowsShare(),
        rlvaAllowsViewNote: Boolean = gateway.rlvaAllowsViewNote(),
        rlvaAllowsViewScript: Boolean = gateway.rlvaAllowsViewScript(),
        isSecondLifeGrid: Boolean = gateway.isSecondLifeGrid(),
        allowNoCopyRestoreToWorld: Boolean = gateway.allowNoCopyRestoreToWorld(),
    ): InventoryItemActionEligibility {
        val activeWornItemIds = state.activeWornItemIds(
            wornWearables = wornWearables,
            wornAttachmentIds = wornAttachmentIds,
        )
        return evaluate(
            state = state,
            item = item,
            isConnected = isConnected,
            isBusy = isBusy,
            isOutfitMutationBusy = isOutfitMutationBusy,
            isInventoryLockedByRlva = isInventoryLockedByRlva,
            rlvaAllowsRez = rlvaAllowsRez,
            rlvaAllowsShare = rlvaAllowsShare,
            rlvaAllowsViewNote = rlvaAllowsViewNote,
            rlvaAllowsViewScript = rlvaAllowsViewScript,
            activeWornItemIds = activeWornItemIds,
            isSecondLifeGrid = isSecondLifeGrid,
            allowNoCopyRestoreToWorld = allowNoCopyRestoreToWorld,
        )
    }

    /**
     * Wears or attaches [item] (never pre-resolving Trash links to non-trashed targets) after
     * validating live eligibility.
     */
    fun wearItem(
        item: InventoryItem,
        replace: Boolean = false,
        isBusy: Boolean = false,
    ): OutfitActionResult {
        if (!gateway.isConnected()) return OutfitActionResult.NotConnected
        val eligibility = evaluate(item = item, isBusy = isBusy)
        if (!eligibility.canWear) {
            return OutfitActionResult.Failed(blockedWearReason(item, eligibility))
        }
        return gateway.wearItemResult(item, replace = replace)
    }

    /**
     * Rezzes [item] in world (never pre-resolving Trash links to non-trashed targets) after
     * validating live eligibility.
     */
    fun rezItem(
        item: InventoryItem,
        isBusy: Boolean = false,
    ): OutfitActionResult {
        if (!gateway.isConnected()) return OutfitActionResult.NotConnected
        val eligibility = evaluate(item = item, isBusy = isBusy)
        if (!eligibility.canRez) {
            return OutfitActionResult.Failed(blockedRezReason(item, eligibility))
        }
        return gateway.rezInventoryItemResult(item)
    }

    /**
     * Renames [item] to [newName] and records [InventoryUndoCommand.Rename] on [undoCoordinator]
     * when the trimmed name changes.
     */
    suspend fun renameItem(
        item: InventoryItem,
        newName: String,
        isBusy: Boolean = false,
    ): InventoryItemRenameResult {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) {
            return InventoryItemRenameResult.Blocked("Item name cannot be blank.")
        }
        val state = gateway.currentInventory()
        val liveItem = state.findItem(item.id)
            ?: return InventoryItemRenameResult.Blocked("Item is no longer available.")
        val eligibility = evaluate(item = liveItem, isBusy = isBusy, state = state)
        if (!eligibility.canRename) {
            return InventoryItemRenameResult.Blocked(blockedRenameReason(liveItem, eligibility))
        }
        gateway.renameItem(item.id, trimmed)
        val command = if (trimmed != liveItem.name) {
            InventoryUndoCommand.Rename(
                targetId = item.id,
                isFolder = false,
                previousName = liveItem.name,
                newName = trimmed,
            ).also { undoCoordinator.record(it) }
        } else {
            null
        }
        return InventoryItemRenameResult.Renamed(
            itemId = item.id,
            previousName = liveItem.name,
            newName = trimmed,
            undoCommand = command,
        )
    }

    /**
     * Moves [item] to Trash, prunes it from the shared inventory clipboard, and records
     * [InventoryUndoCommand.Trash] on [undoCoordinator].
     */
    suspend fun trashItem(
        item: InventoryItem,
        isBusy: Boolean = false,
    ): InventoryItemTrashResult {
        val state = gateway.currentInventory()
        val liveItem = state.findItem(item.id)
            ?: return InventoryItemTrashResult.Blocked("Item is no longer available.")
        val eligibility = evaluate(item = liveItem, isBusy = isBusy, state = state)
        if (!eligibility.canTrash) {
            return InventoryItemTrashResult.Blocked(blockedTrashReason(liveItem, eligibility))
        }
        val preDeleteState = gateway.currentInventory()
        val priorParentId = liveItem.parentId
        gateway.trashItem(item.id)
        gateway.pruneClipboardOnItemDeleted(item.id, preDeleteState)
        val command = InventoryUndoCommand.Trash(
            entries = listOf(
                InventoryUndoCommand.TrashedEntry(
                    id = item.id,
                    isFolder = false,
                    name = liveItem.name,
                    previousParentId = priorParentId,
                ),
            ),
        )
        undoCoordinator.record(command)
        return InventoryItemTrashResult.Trashed(
            itemId = item.id,
            priorParentId = priorParentId,
            undoCommand = command,
        )
    }

    /**
     * Executes the top inverse command on [undoCoordinator] when connected, idle, and not locked
     * by RLVa `@showinv=n`. When [expectedCommand] is provided, only applies the undo if it is
     * still the top command on the undo stack.
     */
    suspend fun undoLastMutation(
        isBusy: Boolean = false,
        expectedCommand: InventoryUndoCommand? = null,
    ): InventoryUndoOutcome {
        if (isBusy || !gateway.isConnected() || gateway.isInventoryLockedByRlva()) {
            return InventoryUndoOutcome.NothingToApply
        }
        return undoCoordinator.undo(gateway.undoExecutor(), expectedCommand = expectedCommand)
    }

    private fun blockedWearReason(
        item: InventoryItem,
        eligibility: InventoryItemActionEligibility,
    ): String = when {
        eligibility.isInventoryLockedByRlva -> "Inventory is locked by RLVa."
        eligibility.isInTrashOrTargetInTrash -> "Restore \"${item.name}\" from Trash before wearing it."
        !eligibility.isWearableOrAttachable -> "\"${item.name}\" cannot be worn or attached."
        else -> "Cannot wear \"${item.name}\" right now."
    }

    private fun blockedRezReason(
        item: InventoryItem,
        eligibility: InventoryItemActionEligibility,
    ): String = when {
        eligibility.isInventoryLockedByRlva -> "Inventory is locked by RLVa."
        eligibility.isInTrashOrTargetInTrash -> "Restore \"${item.name}\" from Trash before rezzing it."
        !gateway.rlvaAllowsRez() -> "Rezzing is restricted by RLVa."
        else -> "\"${item.name}\" cannot be rezzed in world."
    }

    private fun blockedRenameReason(
        item: InventoryItem,
        eligibility: InventoryItemActionEligibility,
    ): String = when {
        eligibility.isInventoryLockedByRlva -> "Inventory is locked by RLVa."
        !eligibility.capabilities.canRename -> "\"${item.name}\" cannot be renamed."
        else -> "Cannot rename \"${item.name}\" right now."
    }

    private fun blockedTrashReason(
        item: InventoryItem,
        eligibility: InventoryItemActionEligibility,
    ): String = when {
        eligibility.isInventoryLockedByRlva -> "Inventory is locked by RLVa."
        eligibility.isActivelyWorn -> "\"${item.name}\" is currently worn and cannot be moved to Trash."
        !eligibility.capabilities.canMoveToTrash -> "\"${item.name}\" cannot be moved to Trash."
        else -> "Cannot move \"${item.name}\" to Trash right now."
    }

    companion object {
        fun evaluate(
            state: InventoryState,
            item: InventoryItem,
            isConnected: Boolean,
            isBusy: Boolean = false,
            isOutfitMutationBusy: Boolean = false,
            isInventoryLockedByRlva: Boolean = false,
            rlvaAllowsRez: Boolean = true,
            rlvaAllowsShare: Boolean = true,
            rlvaAllowsViewNote: Boolean = true,
            rlvaAllowsViewScript: Boolean = true,
            activeWornItemIds: Set<UUID> = state.activeWornItemIds(),
            isSecondLifeGrid: Boolean = true,
            allowNoCopyRestoreToWorld: Boolean = false,
        ): InventoryItemActionEligibility {
            val capabilities = InventoryActionLogic.capabilitiesFor(
                state = state,
                target = InventoryTarget.Item(item),
                rlvaAllowsRez = rlvaAllowsRez,
                rlvaAllowsShare = rlvaAllowsShare,
                activeWornItemIds = activeWornItemIds,
                isSecondLifeGrid = isSecondLifeGrid,
                allowNoCopyRestoreToWorld = allowNoCopyRestoreToWorld,
            )
            val isInTrashOrTargetInTrash = state.isItemOrTargetInTrash(item)
            val isActivelyWorn = item.id in activeWornItemIds
            val isWearableOrAttachable = InventoryActionLogic.isWearableOrAttachable(state, item)
            val isWearEligible = !isInventoryLockedByRlva &&
                capabilities.canUseItemActions &&
                !isInTrashOrTargetInTrash &&
                isWearableOrAttachable
            val isRezEligible = !isInventoryLockedByRlva &&
                capabilities.canRez &&
                !isInTrashOrTargetInTrash
            val isRenameEligible = !isInventoryLockedByRlva && capabilities.canRename
            val isTrashEligible = !isInventoryLockedByRlva &&
                capabilities.canMoveToTrash &&
                !isActivelyWorn
            val canInteract = isConnected && !isBusy && !isInventoryLockedByRlva
            return InventoryItemActionEligibility(
                capabilities = capabilities,
                isInventoryLockedByRlva = isInventoryLockedByRlva,
                isInTrashOrTargetInTrash = isInTrashOrTargetInTrash,
                isActivelyWorn = isActivelyWorn,
                isWearableOrAttachable = isWearableOrAttachable,
                isWearEligible = isWearEligible,
                isRezEligible = isRezEligible,
                isRenameEligible = isRenameEligible,
                isTrashEligible = isTrashEligible,
                canWear = canInteract && !isOutfitMutationBusy && isWearEligible,
                canRez = canInteract && isRezEligible,
                canRename = canInteract && isRenameEligible,
                canTrash = canInteract && isTrashEligible,
                rlvaAllowsViewNote = rlvaAllowsViewNote,
                rlvaAllowsViewScript = rlvaAllowsViewScript,
            )
        }
    }
}

@Composable
internal fun rememberInventoryItemActionController(
    host: ViewerHost,
): InventoryItemActionController = remember(host, host.inventoryUndoCoordinator) {
    InventoryItemActionController(
        gateway = ViewerHostInventoryItemActionGateway(host),
        undoCoordinator = host.inventoryUndoCoordinator,
    )
}
