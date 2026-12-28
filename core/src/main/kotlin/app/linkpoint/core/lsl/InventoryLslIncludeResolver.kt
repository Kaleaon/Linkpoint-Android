package app.linkpoint.core.lsl

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import kotlinx.coroutines.CancellationException
import java.util.UUID

/**
 * Resolves `#include "name"` directives against an agent's in-memory [InventoryState]
 * (`assetType == 10` LSL scripts) and an optional local-storage reader (e.g. Android SAF),
 * caching fetched script text per preprocessor run.
 */
class InventoryLslIncludeResolver(
    private val inventoryProvider: () -> InventoryState,
    private val fetchAssetText: suspend (assetId: UUID) -> String,
    private val localIncludeReader: (suspend (String) -> String?)? = null,
) : LslIncludeResolver {
    private val fetchedAssetCache = HashMap<UUID, String>()

    override suspend fun resolveInclude(name: String): LslIncludeResult {
        val cleanName = name.trim().replace('\\', '/')
        if (cleanName.isEmpty()) {
            return LslIncludeResult.NotFound()
        }

        val searched = ArrayList<String>(2)

        // 1. Optional local storage include folder (if configured)
        val localReader = localIncludeReader
        if (localReader != null) {
            searched.add("Local folder")
            try {
                val localText = localReader(cleanName)
                if (localText != null) {
                    val decoded = LslUnprocessedBlockCodec.decode(localText).unprocessedSource
                    return LslIncludeResult.Found(
                        content = decoded,
                        resolvedLabel = "Local: $cleanName",
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                return LslIncludeResult.Error(err.message ?: "Local include read failed")
            }
        }

        // 2. Agent inventory (`assetType == 10`, skipping Trash, following AT_LINK)
        searched.add("Inventory")
        val inventory = inventoryProvider()
        val matchedItem = findInventoryScript(inventory, cleanName)
            ?: return LslIncludeResult.NotFound(searchedLocations = searched)

        val assetId = matchedItem.assetId
            ?: return LslIncludeResult.Error("Inventory script \"${matchedItem.name}\" has no readable asset ID")
        // Sentinel (null/blank/invisible/default-avatar/BoM) asset IDs
        // name no readable script:
        // fail closed without fetching or caching under the sentinel key.
        if ((assetId.mostSignificantBits == 0L && assetId.leastSignificantBits == 0L) ||
            assetId == FaceAppearance.BLANK_ID ||
            AvatarTextureSlots.isInvisibleTexture(assetId) ||
            assetId == AvatarTextureSlots.IMG_DEFAULT_AVATAR ||
            AvatarTextureSlots.isBomSentinel(assetId)
        ) {
            return LslIncludeResult.Error("Inventory script \"${matchedItem.name}\" has no readable asset ID")
        }

        val rawText = fetchedAssetCache[assetId] ?: try {
            fetchAssetText(assetId).also { fetchedAssetCache[assetId] = it }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            return LslIncludeResult.Error(err.message ?: "Failed to fetch inventory asset $assetId")
        }

        val decoded = LslUnprocessedBlockCodec.decode(rawText).unprocessedSource
        return LslIncludeResult.Found(
            content = decoded,
            resolvedLabel = "Inventory: ${matchedItem.name}",
        )
    }

    companion object {
        private const val ASSET_TYPE_LSL_TEXT: Int = 10

        internal fun findInventoryScript(inventory: InventoryState, rawQuery: String): InventoryItem? {
            val normalized = rawQuery.trim().replace('\\', '/').trimStart('/')
            if (normalized.isEmpty()) return null

            val pathSegments = normalized.split('/').filter(String::isNotEmpty)
            val leafName = pathSegments.last()
            val requiredFolderSegments = if (pathSegments.size > 1) pathSegments.dropLast(1) else emptyList()
            val candidateNames = buildCandidateNames(leafName)

            var exactMatch: InventoryItem? = null
            var caseInsensitiveMatch: InventoryItem? = null

            for ((folderId, items) in inventory.items) {
                if (inventory.isLibraryFolder(folderId)) continue
                for (rawItem in items) {
                    if (inventory.isItemInTrash(rawItem)) continue
                    val resolved = inventory.resolveItem(rawItem)
                    if (resolved.assetType != ASSET_TYPE_LSL_TEXT) continue
                    if (inventory.isItemInTrash(resolved)) continue
                    if (requiredFolderSegments.isNotEmpty() && !matchesFolderPath(inventory, rawItem.parentId, requiredFolderSegments)) {
                        continue
                    }

                    if (rawItem.name in candidateNames || resolved.name in candidateNames) {
                        if (rawItem.name == leafName || resolved.name == leafName) {
                            return resolved
                        }
                        if (exactMatch == null) exactMatch = resolved
                    } else if (candidateNames.any { it.equals(rawItem.name, ignoreCase = true) || it.equals(resolved.name, ignoreCase = true) }) {
                        if (caseInsensitiveMatch == null) caseInsensitiveMatch = resolved
                    }
                }
            }
            return exactMatch ?: caseInsensitiveMatch
        }

        private fun buildCandidateNames(leafName: String): Set<String> {
            val candidates = LinkedHashSet<String>(3)
            val _ = candidates.add(leafName)
            if (leafName.endsWith(".lsl", ignoreCase = true)) {
                val _ = candidates.add(leafName.dropLast(4))
            } else {
                val _ = candidates.add("$leafName.lsl")
            }
            return candidates
        }

        private fun matchesFolderPath(
            inventory: InventoryState,
            startFolderId: UUID,
            requiredSegments: List<String>,
        ): Boolean {
            var curId: UUID? = startFolderId
            val visited = HashSet<UUID>()
            for (expectedSegment in requiredSegments.asReversed()) {
                val folder = curId?.let { inventory.folders[it] } ?: return false
                if (!visited.add(folder.id)) return false
                if (!folder.name.equals(expectedSegment, ignoreCase = true)) return false
                curId = folder.parentId
            }
            return true
        }
    }
}
