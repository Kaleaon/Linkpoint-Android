package app.linkpoint.core.model

import java.util.UUID

/** Outcome of `ViewerSession.saveWornShapeAs`. */
sealed class ShapeSaveResult {
    data class Success(
        val item: InventoryItem,
        val assetId: UUID,
        val usedUdpFallback: Boolean = false,
    ) : ShapeSaveResult()

    data class BlockedByRlva(
        val reason: String,
    ) : ShapeSaveResult()

    data class NotModifiable(
        val reason: String,
    ) : ShapeSaveResult()

    data class Error(
        val reason: String,
    ) : ShapeSaveResult()
}

/** Standard Second Life / OpenSim wearable slots (including Bakes on Mesh Tattoo, Alpha, Physics, Universal). */
enum class WearableCategory(val label: String) {
    BODY_PART("Body Part"),
    CLOTHING("Clothing"),
    BOM_COMPOSITE("Bakes on Mesh"),
}

enum class WearableType(
    val code: Int,
    val label: String,
    val isBodyPart: Boolean = false,
) {
    SHAPE(0, "Shape", isBodyPart = true),
    SKIN(1, "Skin", isBodyPart = true),
    HAIR(2, "Hair", isBodyPart = true),
    EYES(3, "Eyes", isBodyPart = true),
    SHIRT(4, "Shirt"),
    PANTS(5, "Pants"),
    SHOES(6, "Shoes"),
    SOCKS(7, "Socks"),
    JACKET(8, "Jacket"),
    GLOVES(9, "Gloves"),
    UNDERSHIRT(10, "Undershirt"),
    UNDERPANTS(11, "Underpants"),
    SKIRT(12, "Skirt"),
    ALPHA(13, "Alpha Mask"),
    TATTOO(14, "Tattoo"),
    PHYSICS(15, "Physics"),
    UNIVERSAL(16, "Universal BoM"),
    ;

    val isBomLayer: Boolean get() = this == ALPHA || this == TATTOO || this == UNIVERSAL

    val category: WearableCategory
        get() = when {
            isBodyPart -> WearableCategory.BODY_PART
            isBomLayer -> WearableCategory.BOM_COMPOSITE
            else -> WearableCategory.CLOTHING
        }

    /** Mandatory base body parts (`SHAPE`, `SKIN`, `HAIR`, `EYES`) cannot be removed without a replacement. */
    val isMandatoryBodyPart: Boolean
        get() = this == SHAPE || this == SKIN || this == HAIR || this == EYES

    /** True when multiple wearables can be stacked in this slot (false for mandatory body parts and Physics). */
    val isStackable: Boolean
        get() = !isMandatoryBodyPart && this != PHYSICS

    /**
     * True when multiple ordered wearables may be stacked in this slot simultaneously
     * (clothing and Bakes on Mesh layers). Mandatory body parts and [PHYSICS] allow only one active item.
     */
    val allowsMultipleLayers: Boolean
        get() = isStackable

    /** Lowercase RLVa wearable slot name for `@addoutfit:<slot>` / `@remoutfit:<slot>`. */
    val rlvaName: String get() = name.lowercase()

    companion object {
        /** Second Life server limit on total worn wearables across all slots. */
        const val MAX_WORN_WEARABLES: Int = 60

        fun fromCode(code: Int): WearableType? = entries.firstOrNull { it.code == code }
    }
}

/** Typed stage emitted while uploading or creating a wearable asset. */
sealed interface AppearanceUploadStage {
    data object UploadingShape : AppearanceUploadStage

    data object SavingNewShape : AppearanceUploadStage

    data class UploadingWearable(
        val wearableType: WearableType,
    ) : AppearanceUploadStage

    data class SavingNewWearable(
        val wearableType: WearableType,
    ) : AppearanceUploadStage
}

/** Typed stage emitted while a simulator or legacy appearance bake is in flight. */
enum class AppearanceBakeStage {
    REQUESTING_GRID_BAKE,
    SYNCING_BODY_SHAPE,
    BAKING_APPEARANCE,
}

/** Typed outcome emitted when an appearance upload or bake succeeds. */
sealed interface AppearanceSyncSuccessReason {
    data object SyncedToGrid : AppearanceSyncSuccessReason

    data object BakedOnGrid : AppearanceSyncSuccessReason

    data object SyncedBodyShape : AppearanceSyncSuccessReason

    data object SavedAndSyncedShape : AppearanceSyncSuccessReason

    data class SavedNewShapeBaked(
        val shapeName: String,
    ) : AppearanceSyncSuccessReason

    data class SavedNewShapeSynced(
        val shapeName: String,
    ) : AppearanceSyncSuccessReason

    data class SavedBodyShape(
        val shapeName: String,
    ) : AppearanceSyncSuccessReason

    data class SavedAndEquippedNewShape(
        val shapeName: String,
    ) : AppearanceSyncSuccessReason

    data class SavedWearable(
        val wearableType: WearableType,
        val wearableName: String,
    ) : AppearanceSyncSuccessReason

    data class SavedWearableCopyBaked(
        val wearableName: String,
    ) : AppearanceSyncSuccessReason
}

/** Typed failure reason emitted when an appearance upload or bake fails. */
sealed interface AppearanceSyncFailureReason {
    /** Optional raw server or transport detail for diagnostics and localized fallback wrapping. */
    val diagnosticDetail: String? get() = null

    data object NotConnected : AppearanceSyncFailureReason

    data object RlvaShapeRestricted : AppearanceSyncFailureReason

    data object WornShapeMetadataUnavailable : AppearanceSyncFailureReason

    data object WornShapeNoModify : AppearanceSyncFailureReason

    data object ShapeUploadedBakeFailed : AppearanceSyncFailureReason

    data object WearableUploadedBakeFailed : AppearanceSyncFailureReason

    data class GridBakeHttpError(
        val statusCode: Int,
    ) : AppearanceSyncFailureReason

    data class GridBakeRequestFailed(
        val detail: String? = null,
    ) : AppearanceSyncFailureReason {
        override val diagnosticDetail: String? get() = detail
    }

    data class LegacyBakeFailed(
        val detail: String? = null,
    ) : AppearanceSyncFailureReason {
        override val diagnosticDetail: String? get() = detail
    }

    data class ShapeSyncFailed(
        val detail: String? = null,
    ) : AppearanceSyncFailureReason {
        override val diagnosticDetail: String? get() = detail
    }

    data class SaveShapeFailed(
        val isNewShape: Boolean,
        val detail: String? = null,
    ) : AppearanceSyncFailureReason {
        override val diagnosticDetail: String? get() = detail
    }

    data class SaveWearableFailed(
        val isCopy: Boolean,
        val detail: String? = null,
    ) : AppearanceSyncFailureReason {
        override val diagnosticDetail: String? get() = detail
    }
}

/** Live status of shape upload and server-side or legacy avatar appearance baking. */
sealed class AppearanceSyncState {
    /** No upload or bake is currently active. */
    data object Idle : AppearanceSyncState()

    /** Serialized wearable asset is being uploaded to the grid. */
    data class Uploading(
        val stage: AppearanceUploadStage = AppearanceUploadStage.UploadingShape,
    ) : AppearanceSyncState()

    /** Simulator bake (`UpdateAvatarAppearance` or legacy `AgentSetAppearance`) is in progress. */
    data class Baking(
        val stage: AppearanceBakeStage = AppearanceBakeStage.REQUESTING_GRID_BAKE,
    ) : AppearanceSyncState()

    /** Upload and/or bake completed and was accepted by the simulator. */
    data class Succeeded(
        val outcome: AppearanceSyncSuccessReason = AppearanceSyncSuccessReason.SyncedToGrid,
    ) : AppearanceSyncState()

    /**
     * Upload or bake failed, or the worn Shape requires saving as a new editable copy.
     *
     * When [persisted] is true, the wearable asset upload and equip/COF persistence already
     * succeeded and only the subsequent grid rebake failed.
     */
    data class Failed(
        val failureReason: AppearanceSyncFailureReason,
        val requiresSaveAsNew: Boolean = false,
        val retryable: Boolean = true,
        val persisted: Boolean = false,
    ) : AppearanceSyncState()

    /** True while an upload or bake operation is actively running. */
    val isActive: Boolean get() = this is Uploading || this is Baking
}

/** A wearable slot currently active on the local avatar (from `AgentWearablesUpdate` or local wear actions). */
data class WornWearable(
    val wearableType: WearableType,
    val itemId: UUID,
    val assetId: UUID = UUID(0L, 0L),
    val name: String = "",
) {
    /** Alias for [wearableType]. */
    val type: WearableType get() = wearableType

    /** True when this wearable occupies one of the four mandatory base body-part slots (`SHAPE`, `SKIN`, `HAIR`, `EYES`). */
    val isMandatoryBodyPart: Boolean get() = wearableType.isMandatoryBodyPart
}

/** Typed outcome for outfit, wearable, attachment, rez, and outfit-folder actions. */
sealed interface OutfitActionResult {
    val isSuccess: Boolean get() = this is Success

    /** True when the session already emitted a [ViewerNotice.Error] for this failure outcome. */
    val noticeAlreadyEmitted: Boolean get() = false

    data class Success(
        val itemCount: Int = 1,
        val detail: String? = null,
        val detachedLocalIds: Set<Long> = emptySet(),
        val detachedItemIds: Set<UUID> = emptySet(),
    ) : OutfitActionResult

    data object NotConnected : OutfitActionResult {
        override val noticeAlreadyEmitted: Boolean get() = true
    }

    data class BlockedByRlva(
        val reason: String? = null,
    ) : OutfitActionResult {
        private var _noticeAlreadyEmitted: Boolean = false

        override val noticeAlreadyEmitted: Boolean get() = _noticeAlreadyEmitted

        internal fun withNoticeAlreadyEmitted(): BlockedByRlva = BlockedByRlva(reason).also {
            it._noticeAlreadyEmitted = true
        }
    }

    data class MandatoryBodyPart(
        val wearableType: WearableType? = null,
    ) : OutfitActionResult

    data class UnsupportedItem(
        val assetType: Int? = null,
        val detail: String? = null,
    ) : OutfitActionResult

    data class NotWorn(
        val detail: String? = null,
    ) : OutfitActionResult

    data class AttachmentLimitReached(
        val currentCount: Int,
        val maxCount: Int = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
        val detail: String? = null,
    ) : OutfitActionResult {
        private var _noticeAlreadyEmitted: Boolean = false

        override val noticeAlreadyEmitted: Boolean get() = _noticeAlreadyEmitted

        internal fun withNoticeAlreadyEmitted(): AttachmentLimitReached = AttachmentLimitReached(
            currentCount = currentCount,
            maxCount = maxCount,
            detail = detail,
        ).also {
            it._noticeAlreadyEmitted = true
        }
    }

    data class Failed(
        val reason: String,
    ) : OutfitActionResult {
        private var _noticeAlreadyEmitted: Boolean = false

        override val noticeAlreadyEmitted: Boolean get() = _noticeAlreadyEmitted

        internal fun withNoticeAlreadyEmitted(): Failed = Failed(reason).also {
            it._noticeAlreadyEmitted = true
        }
    }

    /** Formats this outcome into a readable user-facing message while keeping [toString] structured for logs. */
    fun toUserMessage(): String = when (this) {
        is Success -> detail?.takeIf { it.isNotBlank() } ?: "Outfit action succeeded."

        NotConnected -> "Not connected to Second Life. Connect first to make outfit changes."

        is BlockedByRlva -> reason?.takeIf { it.isNotBlank() } ?: "Action is restricted by RLVa."

        is MandatoryBodyPart -> wearableType?.let {
            "Cannot remove required ${it.label} without a replacement."
        } ?: "Cannot remove required body part without a replacement."

        is UnsupportedItem -> detail?.takeIf { it.isNotBlank() }
            ?: "This item type cannot be worn, attached, or rezzed."

        is NotWorn -> detail?.takeIf { it.isNotBlank() } ?: "Item is not currently worn."

        is AttachmentLimitReached -> detail?.takeIf { it.isNotBlank() }
            ?: "Attachment limit reached ($currentCount / $maxCount). Detach an item before adding another."

        is Failed -> reason.takeIf { it.isNotBlank() } ?: "Outfit action failed."
    }
}

/** Typed outcome for saving the current outfit into a new outfit folder. */
sealed interface SaveOutfitResult {
    val isSuccess: Boolean get() = this is Success

    data class Success(
        val folderId: UUID,
        val outfitName: String,
        val linkedItemCount: Int,
        val unconfirmedItemCount: Int = 0,
        val cofUpdated: Boolean = true,
        val skippedBrokenLinkCount: Int = 0,
        val skippedLibraryItemCount: Int = 0,
    ) : SaveOutfitResult

    data class PartialFailure(
        val folderId: UUID,
        val outfitName: String,
        val linkedItemCount: Int,
        val failedItemCount: Int,
        val reason: String? = null,
    ) : SaveOutfitResult

    data class Failed(
        val failureReason: SessionNoticeReason,
        val rolledBack: Boolean = false,
    ) : SaveOutfitResult

    data object NotConnected : SaveOutfitResult
}

/** In-place link description update for an existing kept outfit link. */
data class OutfitLinkDescriptionUpdate(
    val existingItem: InventoryItem,
    val newDescription: String,
)

/** Diff between an existing outfit folder's links and the desired target item UUIDs. */
data class OutfitLinkDiff(
    val staleLinkIds: List<UUID>,
    val missingTargetIds: List<UUID>,
    val descriptionUpdates: List<OutfitLinkDescriptionUpdate> = emptyList(),
) {
    val isEmpty: Boolean
        get() = staleLinkIds.isEmpty() && missingTargetIds.isEmpty() && descriptionUpdates.isEmpty()
}

/**
 * Compute the minimal link diff to reconcile [existingItems] in an outfit folder with
 * [desiredTargetIds] and optional [desiredDescriptions].
 *
 * - Ignores `AT_LINK_FOLDER` (`assetType == 25`) entries.
 * - Unwraps `AT_LINK` (`assetType == 24`) entries to their target `assetId` when present.
 * - Marks `AT_LINK` (`assetType == 24`) entries whose target UUID is not in [desiredTargetIds] — as
 *   well as duplicate links to the same target UUID — as [OutfitLinkDiff.staleLinkIds]. Non-link
 *   items (`assetType != 24`) are never marked stale, though worn non-link items still satisfy
 *   [desiredTargetIds] so duplicate links are not created for them.
 * - For kept `AT_LINK` entries (`assetType == 24`, non-null `assetId`, `id != assetId`) whose target
 *   UUID has an entry in [desiredDescriptions] that differs from the existing link's description,
 *   records an in-place [OutfitLinkDescriptionUpdate] in [OutfitLinkDiff.descriptionUpdates] instead
 *   of marking the link stale. Non-link real items are never emitted in `descriptionUpdates`.
 * - Marks target UUIDs in [desiredTargetIds] not yet present in [existingItems] (preserving
 *   unique desired order) as [OutfitLinkDiff.missingTargetIds].
 */
fun computeOutfitLinkDiff(
    existingItems: List<InventoryItem>,
    desiredTargetIds: Collection<UUID>,
    desiredDescriptions: Map<UUID, String> = emptyMap(),
): OutfitLinkDiff {
    val desiredUnique = LinkedHashSet<UUID>(desiredTargetIds.size)
    for (id in desiredTargetIds) {
        desiredUnique += id
    }
    val keptTargets = HashSet<UUID>()
    val staleLinkIds = ArrayList<UUID>()
    val descriptionUpdates = ArrayList<OutfitLinkDescriptionUpdate>()
    for (item in existingItems) {
        if (item.assetType == 25) continue
        val linkTargetId = item.assetId.takeIf { item.assetType == 24 && it != null && item.id != it }
        val isLink = linkTargetId != null
        val targetId = linkTargetId ?: item.id
        if (targetId in desiredUnique && keptTargets.add(targetId)) {
            if (isLink) {
                val desiredDesc = desiredDescriptions[targetId]
                if (desiredDesc != null && item.description != desiredDesc) {
                    descriptionUpdates += OutfitLinkDescriptionUpdate(
                        existingItem = item,
                        newDescription = desiredDesc,
                    )
                }
            }
            continue
        }
        if (item.assetType == 24) {
            staleLinkIds += item.id
        }
    }
    val missingTargetIds = ArrayList<UUID>()
    for (desiredId in desiredUnique) {
        if (desiredId !in keptTargets) {
            missingTargetIds += desiredId
        }
    }
    return OutfitLinkDiff(
        staleLinkIds = staleLinkIds,
        missingTargetIds = missingTargetIds,
        descriptionUpdates = descriptionUpdates,
    )
}

/** Normalized category buckets for starter avatars projected from the grid Library. */
enum class StarterAvatarCategory {
    MESH,
    CLASSIC,
    FANTASY,
    OTHER,
}

/** Target default starter avatar gender for Second Life / Firestorm Character Test recovery. */
enum class CharacterTestGender {
    MALE,
    FEMALE,
}

/** A read-only Library starter outfit folder projected from `Library/Clothing/Initial Outfits`. */
data class StarterOutfitEntry(
    val folder: InventoryFolder,
    val category: StarterAvatarCategory,
    val categoryLabel: String,
)

/** An organizing category subfolder nested under `My Outfits`. */
data class OutfitCategoryFolderNode(
    val folder: InventoryFolder,
    val parentId: UUID,
    val relativePath: String,
    val directChildCategoryIds: List<UUID> = emptyList(),
    val directOutfitIds: List<UUID> = emptyList(),
    val totalNestedOutfitCount: Int = 0,
)

/** Recursive projection of personal wearable outfits and organizing category subfolders under `My Outfits`. */
data class PersonalOutfitsTree(
    val myOutfitsId: UUID? = null,
    val wearableOutfitFolders: List<InventoryFolder> = emptyList(),
    val categoryFolders: List<OutfitCategoryFolderNode> = emptyList(),
    val relativePathsByFolderId: Map<UUID, String> = emptyMap(),
    val allDescendantFolderIds: Set<UUID> = emptySet(),
)

/**
 * Scoped inventory projection for the Outfits screen, updated only when the Current Outfit Folder,
 * My Outfits folder, active base outfit link, saved outfit folders/contents, or Library starter
 * outfit folders/contents change.
 */
data class OutfitsInventorySnapshot(
    val cofId: UUID? = null,
    val myOutfitsId: UUID? = null,
    val activeBaseOutfitId: UUID? = null,
    val activeOutfitTitle: String? = null,
    val cofItems: List<InventoryItem> = emptyList(),
    val savedOutfitFolders: List<InventoryFolder> = emptyList(),
    val outfitCategoryFolders: List<OutfitCategoryFolderNode> = emptyList(),
    val outfitFolderRelativePaths: Map<UUID, String> = emptyMap(),
    val outfitFolderItems: Map<UUID, List<InventoryItem>> = emptyMap(),
    val cofLoaded: Boolean = false,
    val myOutfitsLoaded: Boolean = false,
    val loadedOutfitFolderIds: Set<UUID> = emptySet(),
    val loadedOutfitCategoryFolderIds: Set<UUID> = emptySet(),
    val linkTargetRevision: Long = 0L,
    val starterOutfitsRootId: UUID? = null,
    val starterOutfitFolders: List<StarterOutfitEntry> = emptyList(),
    val starterOutfitFolderItems: Map<UUID, List<InventoryItem>> = emptyMap(),
    val loadedStarterFolderIds: Set<UUID> = emptySet(),
) {
    val loadedFolderIds: Set<UUID>
        get() = buildSet {
            if (cofLoaded && cofId != null) {
                val _ = add(cofId)
            }
            if (myOutfitsLoaded && myOutfitsId != null) {
                val _ = add(myOutfitsId)
            }
            val _ = addAll(loadedOutfitFolderIds)
            val _ = addAll(loadedOutfitCategoryFolderIds)
        }

    /** Returns the [OutfitCategoryFolderNode] for [folderId], or `null` if not a known category folder. */
    fun categoryFolderById(folderId: UUID?): OutfitCategoryFolderNode? = if (folderId == null) null else outfitCategoryFolders.firstOrNull { it.folder.id == folderId }

    /** Returns direct child category subfolders under [parentId] (or under `My Outfits` when `null`). */
    fun directChildCategories(parentId: UUID?): List<OutfitCategoryFolderNode> {
        val targetParentId = parentId ?: myOutfitsId ?: return emptyList()
        return outfitCategoryFolders.filter { it.parentId == targetParentId }
    }

    /** Returns direct wearable outfit folders under [parentId] (or under `My Outfits` when `null`). */
    fun directWearableOutfits(parentId: UUID?): List<InventoryFolder> {
        val targetParentId = parentId ?: myOutfitsId ?: return emptyList()
        return savedOutfitFolders.filter { it.parentId == targetParentId }
    }

    /**
     * Resolves the ordered breadcrumb chain of category folders from the top-level child of
     * `My Outfits` down to [currentFolderId] (empty when at `My Outfits` root or unknown).
     */
    fun breadcrumbTrail(currentFolderId: UUID?): List<OutfitCategoryFolderNode> {
        if (currentFolderId == null || currentFolderId == myOutfitsId) return emptyList()
        val byId = outfitCategoryFolders.associateBy { it.folder.id }
        val trail = ArrayList<OutfitCategoryFolderNode>()
        val visited = HashSet<UUID>()
        var cursor: UUID? = currentFolderId
        while (cursor != null && cursor != myOutfitsId && visited.add(cursor)) {
            val node = byId[cursor] ?: break
            val _ = trail.add(node)
            cursor = node.parentId
        }
        trail.reverse()
        return trail
    }

    /**
     * Returns the parent category folder UUID for [currentFolderId], or `null` when stepping up
     * returns to the `My Outfits` root.
     */
    fun parentCategoryFolderId(currentFolderId: UUID?): UUID? {
        val node = categoryFolderById(currentFolderId) ?: return null
        return node.parentId.takeUnless { it == myOutfitsId }
    }
}

/** Standard Second Life attachment point IDs (0 = Default/Last worn, 1..55). */
object AttachmentPoints {
    val ALL: List<Pair<Int, String>> =
        listOf(
            0 to "Default",
            1 to "Chest",
            2 to "Skull",
            3 to "Left Shoulder",
            4 to "Right Shoulder",
            5 to "Left Hand",
            6 to "Right Hand",
            7 to "Left Foot",
            8 to "Right Foot",
            9 to "Spine",
            10 to "Pelvis",
            11 to "Mouth",
            12 to "Chin",
            13 to "Left Ear",
            14 to "Right Ear",
            15 to "Left Eyeball",
            16 to "Right Eyeball",
            17 to "Nose",
            18 to "Right Upper Arm",
            19 to "Right Forearm",
            20 to "Left Upper Arm",
            21 to "Left Forearm",
            22 to "Right Hip",
            23 to "Right Upper Leg",
            24 to "Right Lower Leg",
            25 to "Left Hip",
            26 to "Left Upper Leg",
            27 to "Left Lower Leg",
            28 to "Stomach",
            29 to "Left Pec",
            30 to "Right Pec",
            31 to "HUD Center 2",
            32 to "HUD Top Right",
            33 to "HUD Top",
            34 to "HUD Top Left",
            35 to "HUD Center",
            36 to "HUD Bottom Left",
            37 to "HUD Bottom",
            38 to "HUD Bottom Right",
            39 to "Neck",
            40 to "Avatar Center",
            41 to "Left Ring Finger",
            42 to "Right Ring Finger",
            43 to "Tail Base",
            44 to "Tail Tip",
            45 to "Left Wing",
            46 to "Right Wing",
            47 to "Jaw",
            48 to "Alt Left Ear",
            49 to "Alt Right Ear",
            50 to "Alt Left Eye",
            51 to "Alt Right Eye",
            52 to "Tongue",
            53 to "Groin",
            54 to "Left Hind Foot",
            55 to "Right Hind Foot",
        )

    fun nameOf(point: Int): String = ALL.firstOrNull { it.first == point }?.second ?: "Point $point"

    fun isHud(point: Int): Boolean = point in 31..38
}
