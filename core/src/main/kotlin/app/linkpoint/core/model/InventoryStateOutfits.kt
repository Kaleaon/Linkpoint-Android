package app.linkpoint.core.model

import app.linkpoint.core.util.LocaleCollation
import java.util.Locale
import java.util.UUID

private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")
private val MALE_STARTER_TOKENS = setOf("male", "boy", "man", "men", "roth", "adam")
private val FEMALE_STARTER_TOKENS = setOf("female", "girl", "woman", "women", "ruth", "eve")

/**
 * Locates the read-only `Library/Clothing/Initial Outfits` root folder (with fallback to a
 * direct `Library/Initial Outfits` child for grids with flatter Library trees).
 */
internal fun InventoryState.resolveStarterOutfitsRootIdHelper(): UUID? {
    val libRoot = libraryRootId ?: return null
    val libChildren = children(libRoot)
    for (child in libChildren) {
        if (!isLibraryFolder(child.id)) continue
        if (child.name.trim().equals("Clothing", ignoreCase = true) || child.typeDefault == 5) {
            val initialOutfits = children(child.id).firstOrNull { sub ->
                isLibraryFolder(sub.id) && sub.name.trim().equals("Initial Outfits", ignoreCase = true)
            }
            if (initialOutfits != null) return initialOutfits.id
        }
    }
    return libChildren.firstOrNull { child ->
        isLibraryFolder(child.id) && child.name.trim().equals("Initial Outfits", ignoreCase = true)
    }?.id
}

/**
 * Collects read-only starter avatar outfit folders under `Library/Clothing/Initial Outfits`,
 * deriving each entry's [StarterAvatarCategory] from nested Library category subfolders.
 *
 * When [requireLoadedLeaves] is `true`, non-outfit folders (`typeDefault != 47`) with zero
 * cached subfolders that are not yet in [InventoryState.loaded] are skipped so unloaded category
 * folders are not misclassified as leaf outfits.
 */
internal fun InventoryState.collectStarterOutfitEntriesHelper(
    requireLoadedLeaves: Boolean = false,
): Pair<UUID?, List<StarterOutfitEntry>> {
    val starterRootId = resolveStarterOutfitsRootId() ?: return null to emptyList()
    if (!isLibraryFolder(starterRootId)) return null to emptyList()
    val entries = ArrayList<StarterOutfitEntry>()
    val visited = HashSet<UUID>()
    val _ = visited.add(starterRootId)

    fun walk(parentId: UUID, inheritedCategoryName: String?, depth: Int) {
        if (depth > 4) return
        for (child in children(parentId)) {
            if (!visited.add(child.id) || !isLibraryFolder(child.id)) continue
            val subFolders = children(child.id).filter { isLibraryFolder(it.id) }
            if (subFolders.isNotEmpty() && child.typeDefault != 47) {
                val nextCategoryName = inheritedCategoryName ?: child.name.trim().takeIf { it.isNotEmpty() }
                walk(child.id, nextCategoryName, depth + 1)
            } else {
                if (requireLoadedLeaves && child.typeDefault != 47 && child.id !in loaded) continue
                val category = classifyStarterAvatarCategory(inheritedCategoryName, child.name)
                val label = when (category) {
                    StarterAvatarCategory.MESH -> "Mesh"
                    StarterAvatarCategory.CLASSIC -> "Classic"
                    StarterAvatarCategory.FANTASY -> "Fantasy"
                    StarterAvatarCategory.OTHER -> inheritedCategoryName?.takeIf { it.isNotBlank() } ?: "Other"
                }
                val _ = entries.add(
                    StarterOutfitEntry(
                        folder = child,
                        category = category,
                        categoryLabel = label,
                    ),
                )
            }
        }
    }

    walk(starterRootId, inheritedCategoryName = null, depth = 0)
    entries.sortWith(compareBy(LocaleCollation.stringComparator()) { it.folder.name })
    return starterRootId to entries
}

/**
 * Resolves the Library starter avatar folder for Character Test under `Library/Clothing/Initial Outfits`
 * (or `Library/Initial Outfits`). Prefers exact Second Life names (`"Male Shape & Outfit"` /
 * `"Female Shape & Outfit"`), then deterministically falls back to classic or matching-gender
 * starter folders for OpenSim grids, returning `null` if no suitable starter folder exists.
 */
internal fun InventoryState.resolveCharacterTestStarterFolderHelper(gender: CharacterTestGender): InventoryFolder? {
    val (_, entries) = collectStarterOutfitEntries(requireLoadedLeaves = true)
    if (entries.isEmpty()) return null
    val exactName = when (gender) {
        CharacterTestGender.MALE -> "Male Shape & Outfit"
        CharacterTestGender.FEMALE -> "Female Shape & Outfit"
    }
    entries.firstOrNull { it.folder.name.trim().equals(exactName, ignoreCase = true) }?.let { return it.folder }
    val (positiveTokens, negativeTokens) = when (gender) {
        CharacterTestGender.MALE -> MALE_STARTER_TOKENS to FEMALE_STARTER_TOKENS
        CharacterTestGender.FEMALE -> FEMALE_STARTER_TOKENS to MALE_STARTER_TOKENS
    }
    fun matchesGender(name: String): Boolean {
        val tokens = name.lowercase(java.util.Locale.US).split(NON_ALNUM_REGEX).filter { it.isNotEmpty() }.toSet()
        return tokens.any { it in positiveTokens } && tokens.none { it in negativeTokens }
    }
    entries.firstOrNull { it.category == StarterAvatarCategory.CLASSIC && matchesGender(it.folder.name) }
        ?.let { return it.folder }
    return entries.firstOrNull { matchesGender(it.folder.name) }?.folder
}

/**
 * Returns unloaded Library folder IDs along `Library -> Clothing -> Initial Outfits` and its
 * starter category subfolders so Character Test can load starter folders on demand.
 */
internal fun InventoryState.unloadedCharacterTestLibraryFolderIdsHelper(): List<UUID> {
    val libRoot = libraryRootId ?: return emptyList()
    if (libRoot !in loaded) return listOf(libRoot)
    val starterRootId = resolveStarterOutfitsRootId()
    if (starterRootId == null) {
        val unloadedClothing = children(libRoot)
            .filter { isLibraryFolder(it.id) && it.id !in loaded && (it.name.trim().equals("Clothing", ignoreCase = true) || it.typeDefault == 5) }
            .map { it.id }
        return unloadedClothing
    }
    if (starterRootId !in loaded) return listOf(starterRootId)
    val result = ArrayList<UUID>()
    val visited = HashSet<UUID>()
    val _ = visited.add(starterRootId)
    fun collectUnloaded(parentId: UUID, depth: Int) {
        if (depth > 2) return
        for (child in children(parentId)) {
            if (!visited.add(child.id) || !isLibraryFolder(child.id) || child.typeDefault == 47) continue
            if (child.id !in loaded) {
                val _ = result.add(child.id)
            } else {
                collectUnloaded(child.id, depth + 1)
            }
        }
    }
    collectUnloaded(starterRootId, depth = 0)
    return result
}

/**
 * Classifies whether a personal folder under `My Outfits` is a wearable outfit following
 * Firestorm `LLOutfitListBase::isOutfitFolder` rules:
 * - `FT_OUTFIT` (`typeDefault == 47`) is always a wearable outfit.
 * - Legacy `FT_NONE` (`typeDefault == -1`) folders with zero child folders and more than
 *   three direct items are also treated as wearable outfits.
 * - Other child folders are organizing category folders.
 */
internal fun InventoryState.isWearableOutfitFolderHelper(folder: InventoryFolder): Boolean {
    if (isLibraryFolder(folder.id)) return false
    if (folder.typeDefault == 47) return true
    if (folder.typeDefault == -1) {
        val hasPersonalSubfolders = children(folder.id).any { !isLibraryFolder(it.id) }
        if (hasPersonalSubfolders) return false
        val directItemCount = items[folder.id].orEmpty().size
        return directItemCount > 3
    }
    return false
}

/**
 * Recursively collects wearable personal outfits and organizing category subfolders under
 * `My Outfits` (`typeDefault == 48`), mirroring the depth cap (up to 4 subfolder levels) and
 * visited-UUID cycle guard from [collectStarterOutfitEntries].
 */
internal fun InventoryState.collectPersonalOutfitsTreeHelper(
    myOutfitsId: UUID? = personalSystemFolderId(48),
): PersonalOutfitsTree {
    if (myOutfitsId == null || isLibraryFolder(myOutfitsId)) {
        return PersonalOutfitsTree(myOutfitsId = myOutfitsId)
    }
    val wearableOutfits = ArrayList<InventoryFolder>()
    val categoryNodes = ArrayList<OutfitCategoryFolderNode>()
    val relativePaths = LinkedHashMap<UUID, String>()
    val allDescendants = LinkedHashSet<UUID>()
    val visited = HashSet<UUID>()
    val _ = visited.add(myOutfitsId)

    fun walk(parentId: UUID, parentRelativePath: String, depth: Int): Int {
        if (depth > 4) return 0
        var subtreeWearableCount = 0
        for (child in children(parentId)) {
            if (!visited.add(child.id) || isLibraryFolder(child.id)) continue
            val _ = allDescendants.add(child.id)
            if (isWearableOutfitFolder(child)) {
                val _ = wearableOutfits.add(child)
                if (parentRelativePath.isNotEmpty()) {
                    val _ = relativePaths.put(child.id, parentRelativePath)
                }
                subtreeWearableCount++
            } else {
                val childName = child.name.trim()
                val childRelativePath = when {
                    parentRelativePath.isEmpty() -> childName
                    childName.isEmpty() -> parentRelativePath
                    else -> "$parentRelativePath / $childName"
                }
                if (childRelativePath.isNotEmpty()) {
                    val _ = relativePaths.put(child.id, childRelativePath)
                }
                val nodeIndex = categoryNodes.size
                val _ = categoryNodes.add(
                    OutfitCategoryFolderNode(
                        folder = child,
                        parentId = parentId,
                        relativePath = childRelativePath,
                    ),
                )
                val nestedCount = walk(child.id, childRelativePath, depth + 1)
                val directChildCategoryIds = ArrayList<UUID>()
                val directOutfitIds = ArrayList<UUID>()
                for (grandChild in children(child.id)) {
                    if (grandChild.id !in allDescendants) continue
                    if (isWearableOutfitFolder(grandChild)) {
                        val _ = directOutfitIds.add(grandChild.id)
                    } else {
                        val _ = directChildCategoryIds.add(grandChild.id)
                    }
                }
                categoryNodes[nodeIndex] = categoryNodes[nodeIndex].copy(
                    directChildCategoryIds = directChildCategoryIds,
                    directOutfitIds = directOutfitIds,
                    totalNestedOutfitCount = nestedCount,
                )
                subtreeWearableCount += nestedCount
            }
        }
        return subtreeWearableCount
    }

    val _ = walk(myOutfitsId, parentRelativePath = "", depth = 0)
    return PersonalOutfitsTree(
        myOutfitsId = myOutfitsId,
        wearableOutfitFolders = wearableOutfits,
        categoryFolders = categoryNodes,
        relativePathsByFolderId = relativePaths,
        allDescendantFolderIds = allDescendants,
    )
}

private fun InventoryState.classifyStarterAvatarCategory(
    categoryFolderName: String?,
    outfitName: String,
): StarterAvatarCategory {
    fun matchHint(raw: String): StarterAvatarCategory? {
        val lower = raw.trim().lowercase(java.util.Locale.US)
        if (lower.isEmpty()) return null
        return when {
            "mesh" in lower -> StarterAvatarCategory.MESH

            "classic" in lower -> StarterAvatarCategory.CLASSIC

            "fantasy" in lower ||
                "vampire" in lower ||
                "sci-fi" in lower ||
                "scifi" in lower ||
                "anime" in lower ||
                "animal" in lower ||
                "furry" in lower ||
                "monster" in lower ||
                "myth" in lower ||
                "robot" in lower ||
                "steampunk" in lower -> StarterAvatarCategory.FANTASY

            else -> null
        }
    }
    if (!categoryFolderName.isNullOrBlank()) {
        return matchHint(categoryFolderName) ?: StarterAvatarCategory.OTHER
    }
    return matchHint(outfitName) ?: StarterAvatarCategory.OTHER
}
