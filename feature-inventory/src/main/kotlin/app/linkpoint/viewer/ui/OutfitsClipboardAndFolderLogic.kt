package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.util.LocaleCollation
import java.util.UUID

/** Maximum Second Life inventory folder name length (matches RenameOutfitDialog / core). */
const val MAX_OUTFIT_FOLDER_NAME_LENGTH: Int = 63

data class OutfitClipboardListResult(
    val text: String,
    val itemCount: Int,
)

enum class OutfitFolderNameValidation {
    VALID,
    BLANK,
}

data class OutfitMoveDestination(
    val folderId: UUID,
    val label: String,
    val depth: Int,
    val isCurrentParent: Boolean,
)

/**
 * Formats currently worn wearables and attachments as plain text with one resolved item name per
 * line, sorted by body parts, clothing layers, and attachments.
 */
fun formatWornOutfitClipboardList(
    wearables: List<WornWearable>,
    attachments: List<MergedWornAttachment>,
    wearableFallbackLabel: (WearableType) -> String = { it.label },
): OutfitClipboardListResult {
    val nameComparator = LocaleCollation.stringComparator()
    val groups = partitionWornItems(wearables = wearables, attachments = attachments)
    val bodyNames = groups.bodyAndShape
        .sortedWith(
            compareBy<WornWearable> { it.wearableType.code }
                .thenBy(nameComparator) { it.name.trim() },
        )
        .map { worn -> worn.name.trim().ifEmpty { wearableFallbackLabel(worn.wearableType) } }
        .filter { it.isNotBlank() }

    val clothingNames = groups.clothingAndLayers
        .sortedWith(
            compareBy<WornWearable> { it.wearableType.code }
                .thenBy(nameComparator) { it.name.trim() },
        )
        .map { worn -> worn.name.trim().ifEmpty { wearableFallbackLabel(worn.wearableType) } }
        .filter { it.isNotBlank() }

    val attachmentNames = groups.attachmentsAndHuds
        .map { it.name.trim() }
        .filter { it.isNotBlank() }
        .sortedWith(nameComparator)

    val lines = buildList(bodyNames.size + clothingNames.size + attachmentNames.size) {
        val _ = addAll(bodyNames)
        val _ = addAll(clothingNames)
        val _ = addAll(attachmentNames)
    }
    return OutfitClipboardListResult(
        text = lines.joinToString("\n"),
        itemCount = lines.size,
    )
}

/**
 * Formats a saved outfit folder's items as plain text with one resolved item name per line,
 * sorted by body parts, clothing layers, attachments, and any other items.
 * Folder links (`ASSET_LINK_FOLDER`) are excluded.
 */
fun formatSavedOutfitClipboardList(
    inv: InventoryState,
    items: List<InventoryItem>,
): OutfitClipboardListResult {
    data class RankedItem(
        val bucket: Int,
        val subRank: Int,
        val name: String,
    )

    val ranked = items
        .asSequence()
        .filter { it.assetType != InventoryActionLogic.ASSET_LINK_FOLDER }
        .mapNotNull { item ->
            val resolved = inv.resolveItem(item)
            val displayName = resolved.name.ifBlank { item.name }.trim()
            if (displayName.isEmpty()) return@mapNotNull null
            val effType = inv.effectiveAssetType(item)
            val wearableCode = WearableType.fromCode(resolved.flags and 0xFF)
            val bucket: Int
            val subRank: Int
            when {
                effType == InventoryActionLogic.ASSET_BODY_PART -> {
                    bucket = 0
                    subRank = wearableCode?.takeIf { it.isBodyPart }?.code ?: Int.MAX_VALUE
                }

                effType == InventoryActionLogic.ASSET_CLOTHING -> {
                    val isPhysics = wearableCode == WearableType.PHYSICS
                    bucket = if (isPhysics) 0 else 1
                    subRank = wearableCode?.code ?: Int.MAX_VALUE
                }

                InventoryState.isAttachableAssetType(effType) -> {
                    bucket = 2
                    subRank = 0
                }

                else -> {
                    bucket = 3
                    subRank = 0
                }
            }
            RankedItem(bucket = bucket, subRank = subRank, name = displayName)
        }
        .sortedWith(
            compareBy<RankedItem>({ it.bucket }, { it.subRank })
                .thenBy(LocaleCollation.stringComparator()) { it.name },
        )
        .map { it.name }
        .toList()

    return OutfitClipboardListResult(
        text = ranked.joinToString("\n"),
        itemCount = ranked.size,
    )
}

/** Copies plain text to the Android system clipboard. Returns `true` when written. */
fun copyPlainTextToClipboard(
    context: Context,
    label: String,
    text: String,
): Boolean {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return false
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    return true
}

/** Trims and caps a new outfit folder name to Second Life's 63-character limit. */
fun sanitizeOutfitFolderName(raw: String): String = raw.trim().take(MAX_OUTFIT_FOLDER_NAME_LENGTH)

/** Validates a proposed outfit subfolder name. */
fun validateOutfitFolderName(raw: String): OutfitFolderNameValidation = if (sanitizeOutfitFolderName(raw).isEmpty()) {
    OutfitFolderNameValidation.BLANK
} else {
    OutfitFolderNameValidation.VALID
}

/**
 * Returns `true` when [destinationFolderId] is a valid, cycle-safe destination for moving
 * [folderToMoveId]. Rejects moving a folder into itself, into any of its descendants, into
 * Trash (or a folder inside Trash), into Library, or into Current Outfit.
 */
fun isValidOutfitMoveDestination(
    inv: InventoryState,
    folderToMoveId: UUID,
    destinationFolderId: UUID,
): Boolean {
    if (destinationFolderId == folderToMoveId) return false
    if (destinationFolderId !in inv.folders) return false
    if (inv.isLibraryFolder(destinationFolderId)) return false
    val trashId = inv.trashFolderId()
    if (trashId != null && (destinationFolderId == trashId || inv.isFolderInTrash(destinationFolderId))) {
        return false
    }
    val cofId = inv.personalSystemFolderId(46)
    if (cofId != null && destinationFolderId == cofId) return false
    val subtreeIds = inv.subtreeFolderIds(folderToMoveId)
    if (destinationFolderId in subtreeIds) return false
    return true
}

/**
 * Builds the ordered list of valid move destinations for [folderToMove] under `My Outfits`,
 * starting with the `My Outfits` root followed by all valid category subfolders while excluding
 * [folderToMove] itself, any of its descendants, Trash, and Library folders.
 */
fun buildOutfitMoveDestinations(
    inv: InventoryState,
    snapshot: OutfitsInventorySnapshot,
    folderToMove: InventoryFolder,
    rootLabel: String,
): List<OutfitMoveDestination> {
    val myOutfitsId = snapshot.myOutfitsId ?: return emptyList()
    return buildList {
        if (isValidOutfitMoveDestination(inv, folderToMove.id, myOutfitsId)) {
            val _ = add(
                OutfitMoveDestination(
                    folderId = myOutfitsId,
                    label = rootLabel,
                    depth = 0,
                    isCurrentParent = folderToMove.parentId == myOutfitsId,
                ),
            )
        }
        for (node in snapshot.outfitCategoryFolders) {
            val destId = node.folder.id
            if (!isValidOutfitMoveDestination(inv, folderToMove.id, destId)) continue
            val displayLabel = node.relativePath.ifBlank { node.folder.name }
            val depth = displayLabel.count { it == '/' } + 1
            val _ = add(
                OutfitMoveDestination(
                    folderId = destId,
                    label = displayLabel,
                    depth = depth,
                    isCurrentParent = folderToMove.parentId == destId,
                ),
            )
        }
    }
}
