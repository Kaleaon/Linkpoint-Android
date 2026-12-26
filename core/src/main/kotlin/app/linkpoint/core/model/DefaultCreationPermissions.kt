package app.linkpoint.core.model

/**
 * Six Second Life asset creation categories matching Official SL Viewer and Firestorm
 * `LLFloaterPermsDefault`.
 */
enum class CreationPermissionCategory(val storageKey: String) {
    OBJECTS("objects"),
    UPLOADS("uploads"),
    SCRIPTS("scripts"),
    NOTECARDS("notecards"),
    GESTURES("gestures"),
    WEARABLES("wearables"),
}

/**
 * Immutable default creation permissions for a single [CreationPermissionCategory].
 *
 * Enforces the Second Life invariant that Next Owner must retain at least Copy
 * ([ObjectPermissionsLogic.PERM_COPY]) or Transfer ([ObjectPermissionsLogic.PERM_TRANSFER]).
 */
data class CategoryDefaultPermissions(
    val nextOwnerModify: Boolean = true,
    val nextOwnerCopy: Boolean = true,
    val nextOwnerTransfer: Boolean = true,
    val shareWithGroup: Boolean = false,
    val allowEveryoneCopy: Boolean = false,
) {
    /** Sanitized Next Owner U32 permission mask (always includes [ObjectPermissionsLogic.PERM_MOVE]). */
    val nextOwnerMask: Long
        get() {
            var desired = ObjectPermissionsLogic.PERM_MOVE
            if (nextOwnerModify) desired = desired or ObjectPermissionsLogic.PERM_MODIFY
            if (nextOwnerCopy) desired = desired or ObjectPermissionsLogic.PERM_COPY
            if (nextOwnerTransfer) desired = desired or ObjectPermissionsLogic.PERM_TRANSFER
            return ObjectPermissionsLogic.sanitizeNextOwnerMask(
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                desiredNextOwnerMask = desired,
            )
        }

    /** Sanitized Group U32 permission mask (`GROUP_SHARE_MASK` when [shareWithGroup] is true, else `0`). */
    val groupMask: Long
        get() = ObjectPermissionsLogic.sanitizeGroupMask(
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
            shareWithGroup = shareWithGroup,
        )

    /** Sanitized Everyone U32 permission mask (`PERM_COPY` when [allowEveryoneCopy] is true, else `0`). */
    val everyoneMask: Long
        get() = ObjectPermissionsLogic.sanitizeEveryoneMask(
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
            allowCopy = allowEveryoneCopy,
            allowMove = false,
        )

    /**
     * Returns a sanitized copy enforcing that Next Owner keeps at least Copy or Transfer.
     * When [toggledBit] is [ObjectPermissionsLogic.PERM_COPY] or [ObjectPermissionsLogic.PERM_TRANSFER]
     * and both bits would be off, the complementary bit is automatically enabled.
     */
    fun sanitized(toggledBit: Long? = null): CategoryDefaultPermissions {
        var desired = ObjectPermissionsLogic.PERM_MOVE
        if (nextOwnerModify) desired = desired or ObjectPermissionsLogic.PERM_MODIFY
        if (nextOwnerCopy) desired = desired or ObjectPermissionsLogic.PERM_COPY
        if (nextOwnerTransfer) desired = desired or ObjectPermissionsLogic.PERM_TRANSFER
        val cleanMask = ObjectPermissionsLogic.sanitizeNextOwnerMask(
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
            desiredNextOwnerMask = desired,
            toggledBit = toggledBit,
        )
        return copy(
            nextOwnerModify = (cleanMask and ObjectPermissionsLogic.PERM_MODIFY) != 0L,
            nextOwnerCopy = (cleanMask and ObjectPermissionsLogic.PERM_COPY) != 0L,
            nextOwnerTransfer = (cleanMask and ObjectPermissionsLogic.PERM_TRANSFER) != 0L,
        )
    }

    fun withNextOwnerModify(enabled: Boolean): CategoryDefaultPermissions = copy(nextOwnerModify = enabled).sanitized()

    fun withNextOwnerCopy(enabled: Boolean): CategoryDefaultPermissions = copy(nextOwnerCopy = enabled).sanitized(toggledBit = ObjectPermissionsLogic.PERM_COPY)

    fun withNextOwnerTransfer(enabled: Boolean): CategoryDefaultPermissions = copy(nextOwnerTransfer = enabled).sanitized(toggledBit = ObjectPermissionsLogic.PERM_TRANSFER)

    fun withShareWithGroup(enabled: Boolean): CategoryDefaultPermissions = copy(shareWithGroup = enabled).sanitized()

    fun withAllowEveryoneCopy(enabled: Boolean): CategoryDefaultPermissions = copy(allowEveryoneCopy = enabled).sanitized()

    /**
     * Returns `true` when these permissions differ from a freshly rezzed transfer-only
     * simulator prim (`nextOwnerMask == PERM_MOVE | PERM_TRANSFER`, `groupMask == 0`, `everyoneMask == 0`).
     */
    fun needsPostRezPermissionsUpdate(): Boolean {
        val clean = sanitized()
        return clean.nextOwnerMask != SIMULATOR_PRIM_DEFAULT_NEXT_OWNER_MASK ||
            clean.groupMask != 0L ||
            clean.everyoneMask != 0L
    }

    /** Compact ASCII encoding for SharedPreferences persistence (`M/m`, `C/c`, `T/t`, `G/g`, `E/e`). */
    fun encode(): String {
        val clean = sanitized()
        return buildString(5) {
            val _ = append(if (clean.nextOwnerModify) 'M' else 'm')
            val _ = append(if (clean.nextOwnerCopy) 'C' else 'c')
            val _ = append(if (clean.nextOwnerTransfer) 'T' else 't')
            val _ = append(if (clean.shareWithGroup) 'G' else 'g')
            val _ = append(if (clean.allowEveryoneCopy) 'E' else 'e')
        }
    }

    companion object {
        const val DEFAULT_NEXT_OWNER_MASK: Long =
            ObjectPermissionsLogic.PERM_MOVE or ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS

        const val SIMULATOR_PRIM_DEFAULT_NEXT_OWNER_MASK: Long =
            ObjectPermissionsLogic.PERM_MOVE or ObjectPermissionsLogic.PERM_TRANSFER

        val DEFAULT = CategoryDefaultPermissions()

        fun decode(raw: String?): CategoryDefaultPermissions {
            if (raw.isNullOrBlank() || raw.length < 5) return DEFAULT
            return CategoryDefaultPermissions(
                nextOwnerModify = raw[0] == 'M',
                nextOwnerCopy = raw[1] == 'C',
                nextOwnerTransfer = raw[2] == 'T',
                shareWithGroup = raw[3] == 'G',
                allowEveryoneCopy = raw[4] == 'E',
            ).sanitized()
        }
    }
}

/**
 * Per-category default creation permissions persisted across sessions and applied when
 * rezzing objects, uploading assets, or creating inventory items.
 */
data class DefaultCreationPermissions(
    val objects: CategoryDefaultPermissions = CategoryDefaultPermissions.DEFAULT,
    val uploads: CategoryDefaultPermissions = CategoryDefaultPermissions.DEFAULT,
    val scripts: CategoryDefaultPermissions = CategoryDefaultPermissions.DEFAULT,
    val notecards: CategoryDefaultPermissions = CategoryDefaultPermissions.DEFAULT,
    val gestures: CategoryDefaultPermissions = CategoryDefaultPermissions.DEFAULT,
    val wearables: CategoryDefaultPermissions = CategoryDefaultPermissions.DEFAULT,
) {
    fun forCategory(category: CreationPermissionCategory): CategoryDefaultPermissions = when (category) {
        CreationPermissionCategory.OBJECTS -> objects
        CreationPermissionCategory.UPLOADS -> uploads
        CreationPermissionCategory.SCRIPTS -> scripts
        CreationPermissionCategory.NOTECARDS -> notecards
        CreationPermissionCategory.GESTURES -> gestures
        CreationPermissionCategory.WEARABLES -> wearables
    }.sanitized()

    fun withCategory(
        category: CreationPermissionCategory,
        permissions: CategoryDefaultPermissions,
    ): DefaultCreationPermissions {
        val clean = permissions.sanitized()
        return when (category) {
            CreationPermissionCategory.OBJECTS -> copy(objects = clean)
            CreationPermissionCategory.UPLOADS -> copy(uploads = clean)
            CreationPermissionCategory.SCRIPTS -> copy(scripts = clean)
            CreationPermissionCategory.NOTECARDS -> copy(notecards = clean)
            CreationPermissionCategory.GESTURES -> copy(gestures = clean)
            CreationPermissionCategory.WEARABLES -> copy(wearables = clean)
        }
    }

    /**
     * Resolve the category default for a numeric Second Life `AssetType` code:
     * `5` (AT_CLOTHING) / `13` (AT_BODYPART) -> wearables, `6` (AT_OBJECT) -> objects,
     * `7` (AT_NOTECARD) -> notecards, `10` (AT_LSL_TEXT) -> scripts, `21` (AT_GESTURE) -> gestures.
     */
    fun forAssetTypeCode(assetTypeCode: Int): CategoryDefaultPermissions = when (assetTypeCode) {
        5, 13 -> wearables
        6 -> objects
        7 -> notecards
        10 -> scripts
        21 -> gestures
        else -> uploads
    }.sanitized()

    /** Resolve the category default for a `NewFileAgentInventory` LLSD `asset_type` / `inventory_type`. */
    fun forUploadAssetType(
        assetType: String,
        inventoryType: String = "",
    ): CategoryDefaultPermissions {
        val normalizedAsset = assetType.trim().lowercase()
        val normalizedInv = inventoryType.trim().lowercase()
        return when {
            normalizedAsset == "notecard" || normalizedInv == "notecard" -> notecards
            normalizedAsset == "lsltext" || normalizedAsset == "lslbyte" || normalizedInv == "script" -> scripts
            normalizedAsset == "gesture" || normalizedInv == "gesture" -> gestures
            normalizedAsset == "clothing" || normalizedAsset == "bodypart" || normalizedInv == "wearable" -> wearables
            else -> uploads
        }.sanitized()
    }

    fun sanitized(): DefaultCreationPermissions = DefaultCreationPermissions(
        objects = objects.sanitized(),
        uploads = uploads.sanitized(),
        scripts = scripts.sanitized(),
        notecards = notecards.sanitized(),
        gestures = gestures.sanitized(),
        wearables = wearables.sanitized(),
    )

    companion object {
        val DEFAULT = DefaultCreationPermissions()
    }
}
