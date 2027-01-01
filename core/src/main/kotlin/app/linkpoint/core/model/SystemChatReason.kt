package app.linkpoint.core.model

import app.linkpoint.core.tools.PresenceNoticeFormatter
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.PresenceTransitionReason
import java.util.UUID

/** Decision verb for script permission audit/chat notices. */
enum class ScriptPermissionActionKind {
    GRANTED,
    DENIED,
    IGNORED,
}

/** DeRez destination category for simulator rejection notices. */
enum class DeRezActionKind {
    MOVE_TO_TRASH,
    RETURN_OBJECT,
    TAKE_OBJECT,
    DEREZ_OBJECT,
}

/** Target verb for background Library-to-My-Inventory copy notices. */
enum class LibraryCopyActionKind {
    WEAR,
    ADD,
    ATTACH,
    REZ,
}

/** Scope of a batch attachment detach notice. */
enum class DetachBatchKind {
    ALL_ATTACHMENTS,
    BODY_ATTACHMENTS,
    HUDS,
}

/** Auto-decline reason for incoming inventory offers. */
enum class InventoryOfferAutoDeclineReason {
    BUSY,
    DO_NOT_DISTURB,
    MUTED,
    RLVA,
}

/**
 * Pure-JVM typed reason for [ChatKind.SYSTEM] chat entries and [OutfitActionResult.Success]
 * feedback banners. Localized at render time in `:viewer-ui-components` while [toDiagnosticEnglish]
 * preserves deterministic English fallback text for logs, diagnostics, and JVM unit tests.
 */
sealed interface SystemChatReason {
    /** Deterministic English fallback text for logs, diagnostics, and pure-JVM unit tests. */
    fun toDiagnosticEnglish(): String

    /**
     * Returns a copy of this reason with resident names replaced by [fallback] when RLVa
     * `@shownames=n` or Privacy Shield is active, enabling locale-agnostic name redaction.
     */
    fun redactResidentNames(fallback: String): SystemChatReason = this

    /** Simulator-originated or caller-already-localized system text that must not be rewritten. */
    data class RawServerNotice(val text: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = text
    }

    // --- Avatar Health & Animation Explorer ---

    data class AvatarHealthStoppedAnimations(val count: Int) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "[Avatar Health] Stopped active animations (count=$count)"
    }

    data class AvatarHealthStoppedAnimationsAndRevokedObjects(
        val animationCount: Int,
        val objectCount: Int,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "[Avatar Health] Stopped animations (count=$animationCount) and revoked objects (count=$objectCount)"
    }

    data class AnimationExplorerStoppedSingle(val animationId: UUID) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "[Animation Explorer] Stopped 1 animation on your avatar ($animationId)"
    }

    data class AnimationExplorerStoppedWithRevoke(
        val animationId: UUID,
        val revokedSource: Boolean,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "[Animation Explorer] Stopped animation ($animationId), revokedSource=$revokedSource"
    }

    data class AvatarHealthRequestedAttachmentResync(val count: Int) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "[Avatar Health] Requested attachment resync (count=$count)"
    }

    data object AvatarHealthFullResetComplete : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "[Avatar Health] Full avatar reset complete"
    }

    data class AvatarHealthCharacterTestNoStarter(val gender: CharacterTestGender) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "[Avatar Health] Character Test ($gender) failed: no matching Library starter folder found"
    }

    data class AvatarHealthCharacterTestBackupFailed(
        val gender: CharacterTestGender,
        val detail: String? = null,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = if (detail != null) {
            "[Avatar Health] Character Test ($gender) aborted: outfit backup failed ($detail)"
        } else {
            "[Avatar Health] Character Test ($gender) aborted: outfit backup failed"
        }
    }

    data class AvatarHealthCharacterTestApplied(
        val gender: CharacterTestGender,
        val starterFolderName: String,
        val backupOutfitName: String? = null,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "[Avatar Health] Character Test ($gender) applied starter=\"$starterFolderName\"" +
            (backupOutfitName?.let { " backup=\"$it\"" } ?: "")
    }

    data class AvatarHealthCharacterTestBlockedByRlva(
        val gender: CharacterTestGender,
        val rlvaReason: String,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "[Avatar Health] Character Test ($gender) blocked by RLVa: $rlvaReason"
    }

    data class AvatarHealthCharacterTestFailed(
        val gender: CharacterTestGender,
        val detail: String,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "[Avatar Health] Character Test ($gender) failed: $detail"
    }

    // --- Presence ---

    data class PresenceTransition(
        val status: PresenceStatus,
        val reason: PresenceTransitionReason,
        val fallbackEnglish: String = PresenceNoticeFormatter.Default.formatStatusTransition(status, reason),
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = fallbackEnglish
    }

    // --- Asset Uploads & Snapshots ---

    data object PostedSnapshotToProfileFeed : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Posted snapshot to Profile Feed"
    }

    data object SentSnapshotPostcard : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Sent snapshot postcard"
    }

    data class UploadedAsset(
        val assetType: String,
        val name: String,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Uploaded $assetType \"$name\""
    }

    // --- Attachments, Wearables & Outfits ---

    data class AlreadyLoadingLinkedItem(val itemName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Already loading linked item \"$itemName\"…"
    }

    data class LoadingLinkedItem(val itemName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Loading linked item \"$itemName\"…"
    }

    data class AlreadyCopyingLibraryItem(val itemName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Already copying \"$itemName\" to My Inventory…"
    }

    data class CopyingLibraryItem(
        val itemName: String,
        val action: LibraryCopyActionKind,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String {
            val verb = when (action) {
                LibraryCopyActionKind.WEAR -> "wear"
                LibraryCopyActionKind.ADD -> "add"
                LibraryCopyActionKind.ATTACH -> "attach"
                LibraryCopyActionKind.REZ -> "rez"
            }
            return "Copying \"$itemName\" to My Inventory to $verb…"
        }
    }

    data class AttachingItem(
        val itemName: String,
        val add: Boolean,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = if (add) "Adding $itemName…" else "Attaching $itemName…"
    }

    data object DetachedAttachment : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Detached attachment"
    }

    data class DetachedBatch(
        val detachedCount: Int,
        val scope: DetachBatchKind,
        val skippedRlvaCount: Int = 0,
        val skippedUnknownCount: Int = 0,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String {
            val itemWord = when (scope) {
                DetachBatchKind.ALL_ATTACHMENTS -> if (detachedCount == 1) "attachment" else "attachments"
                DetachBatchKind.BODY_ATTACHMENTS -> if (detachedCount == 1) "body attachment" else "body attachments"
                DetachBatchKind.HUDS -> if (detachedCount == 1) "HUD" else "HUDs"
            }
            val notes = buildList {
                if (skippedRlvaCount > 0) add("$skippedRlvaCount locked by RLVa")
                if (skippedUnknownCount > 0) {
                    val unresolvedWord = if (skippedUnknownCount == 1) "unresolved attachment" else "unresolved attachments"
                    add("$skippedUnknownCount $unresolvedWord skipped")
                }
            }
            return if (notes.isNotEmpty()) {
                "Detached $detachedCount $itemWord (${notes.joinToString(", ")})"
            } else {
                "Detached $detachedCount $itemWord"
            }
        }
    }

    data class AttachingWorldObject(val localId: Long) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Attaching world object #$localId…"
    }

    data class DroppingSceneObject(val localId: Long) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Dropping scene object #$localId…"
    }

    data class DropRequestedForWornObject(val localId: Long) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Drop requested for worn object #$localId"
    }

    data class DetachingSceneObject(val localId: Long) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Detaching scene object #$localId…"
    }

    data class DetachedWornObject(val localId: Long) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Detached worn object #$localId"
    }

    data class WearingItemInSlot(
        val itemName: String,
        val slot: WearableType,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Wearing $itemName (${slot.label})"
    }

    data class TookOffWearable(val label: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Took off $label"
    }

    data class TookOffWearableSlotLayers(
        val count: Int,
        val slot: WearableType,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Took off $count ${slot.label} layers"
    }

    data class TookOffWearableSlot(val slot: WearableType) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Took off ${slot.label}"
    }

    data class UpdatedWearableLayerOrder(val slot: WearableType) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Updated layer order for ${slot.label}"
    }

    data class RemovedClothingItems(
        val removedCount: Int,
        val skippedRlvaCount: Int = 0,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String {
            val itemWord = if (removedCount == 1) "clothing item" else "clothing items"
            return if (skippedRlvaCount > 0) {
                "Removed $removedCount $itemWord ($skippedRlvaCount locked by RLVa)"
            } else {
                "Removed $removedCount $itemWord"
            }
        }
    }

    data class WearingFolderItems(
        val count: Int,
        val folderName: String,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Wearing $count item${if (count == 1) "" else "s"} from $folderName…"
    }

    data class CofSyncFailedForFolder(val folderName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Failed to sync Current Outfit Folder for \"$folderName\"."
    }

    data class CopiedLibraryOutfitAndApplied(
        val folderName: String,
        val itemCount: Int,
        val replace: Boolean,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String {
            val verb = if (replace) "wore" else "added"
            return "Copied \"$folderName\" to My Inventory and $verb $itemCount item${if (itemCount == 1) "" else "s"}."
        }
    }

    data class AppliedOutfit(
        val folderName: String,
        val itemCount: Int,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Applied outfit \"$folderName\" ($itemCount items)"
    }

    data class AppliedOutfitShort(val folderName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Applied outfit \"$folderName\""
    }

    data object RequestedAppearanceRebake : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Requested Bakes on Mesh & wearable rebake"
    }

    data class FailedToSaveOutfit(
        val outfitName: String,
        val detail: String,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Failed to save outfit \"$outfitName\": $detail"
    }

    data class PartiallySavedOutfit(
        val outfitName: String,
        val savedCount: Int,
        val failedCount: Int,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Partially saved outfit \"$outfitName\" ($savedCount linked, $failedCount failed)"
    }

    data class SavedOutfit(
        val outfitName: String,
        val savedCount: Int,
        val skippedBrokenLinkCount: Int = 0,
        val skippedLibraryItemCount: Int = 0,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String {
            val notes = buildList {
                if (skippedBrokenLinkCount > 0) {
                    add("Skipped $skippedBrokenLinkCount broken link${if (skippedBrokenLinkCount == 1) "" else "s"} in outfit.")
                }
                if (skippedLibraryItemCount > 0) {
                    add("Skipped $skippedLibraryItemCount Library item${if (skippedLibraryItemCount == 1) "" else "s"} that cannot be linked in an outfit.")
                }
            }.joinToString(" ")
            return if (notes.isNotEmpty()) {
                "Saved outfit \"$outfitName\" ($savedCount linked items; $notes)"
            } else {
                "Saved outfit \"$outfitName\" ($savedCount linked items)"
            }
        }
    }

    data class UpdatedOutfit(
        val folderName: String,
        val linkedCount: Int,
        val skippedBrokenLinkCount: Int = 0,
        val skippedLibraryItemCount: Int = 0,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String {
            val notes = buildList {
                if (skippedBrokenLinkCount > 0) {
                    add("Skipped $skippedBrokenLinkCount broken link${if (skippedBrokenLinkCount == 1) "" else "s"} in outfit.")
                }
                if (skippedLibraryItemCount > 0) {
                    add("Skipped $skippedLibraryItemCount Library item${if (skippedLibraryItemCount == 1) "" else "s"} that cannot be linked in an outfit.")
                }
            }.joinToString(" ")
            return if (notes.isNotEmpty()) {
                "Updated \"$folderName\" ($linkedCount linked items; $notes)"
            } else {
                "Updated \"$folderName\" ($linkedCount linked items)"
            }
        }
    }

    data class RemovedItemsFromOutfitFolder(
        val removedCount: Int,
        val folderName: String,
        val skippedRlvaCount: Int = 0,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String {
            val itemWord = if (removedCount == 1) "item" else "items"
            return if (skippedRlvaCount > 0) {
                "Removed $removedCount $itemWord from \"$folderName\" ($skippedRlvaCount locked by RLVa)"
            } else {
                "Removed $removedCount $itemWord from \"$folderName\""
            }
        }
    }

    data object RenamedFolder : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Renamed folder"
    }

    data object DeletedFolder : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Deleted folder"
    }

    data class RezzedItemInWorld(
        val itemName: String,
        val atTargetPosition: Boolean,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = if (atTargetPosition) {
            "Rezzed $itemName in world"
        } else {
            "Rezzed $itemName in front of avatar"
        }
    }

    data class RestoredItemToLastPosition(val itemName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Restored $itemName to last position"
    }

    // --- Autopilot & Movement ---

    data class FollowingResident(val targetName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Following $targetName"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(targetName = fallback)
    }

    data class AutoPilotWalkingTo(val destinationLabel: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Auto-Pilot walking to $destinationLabel"
    }

    data class TargetNoLongerNearby(
        val targetLabel: String,
        val isResident: Boolean = false,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "$targetLabel is no longer nearby"
        override fun redactResidentNames(fallback: String): SystemChatReason = if (isResident) copy(targetLabel = fallback) else this
    }

    data class AutoPilotArrivedAt(val destinationLabel: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Arrived at $destinationLabel"
    }

    data class AutoPilotUnableToReach(val destinationLabel: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Auto-Pilot stopped: unable to reach $destinationLabel"
    }

    // --- Profile, Picks, Classifieds & Notes ---

    data object UpdatedResidentProfile : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Updated resident profile"
    }

    data class SavedPick(val pickName: String?) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Saved pick \"${pickName?.takeIf { it.isNotBlank() } ?: "My Pick"}\""
    }

    data object DeletedPick : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Deleted pick"
    }

    data class PublishedClassified(val classifiedName: String?) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Published classified \"${classifiedName?.takeIf { it.isNotBlank() } ?: "Classified Ad"}\""
    }

    data object DeletedClassified : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Deleted classified"
    }

    data object SavedPrivateResidentNotes : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Saved private resident notes"
    }

    // --- Build Studio, Objects & Scripts ---

    data class RezzedPrimPreset(val preset: PrimPreset) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Rezzed ${preset.label}"
    }

    data class RezzedSkyPlatform(val widthText: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Rezzed ${widthText}m platform beneath avatar"
    }

    data class RezzedFoliage(val speciesName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Rezzed $speciesName"
    }

    data class DuplicatedObjects(
        val count: Int,
        val singleLocalId: Long? = null,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = if (count == 1 && singleLocalId != null) {
            "Duplicated object #$singleLocalId"
        } else {
            "Duplicated $count object(s)"
        }
    }

    data class CopiedObjectsOntoSurface(
        val count: Int,
        val singleLocalId: Long? = null,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = if (count == 1 && singleLocalId != null) {
            "Copied object #$singleLocalId onto surface"
        } else {
            "Copied $count object(s) onto surface"
        }
    }

    data class LinkedObjects(
        val count: Int,
        val rootLocalId: Long,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Linked $count object(s) (root #$rootLocalId)"
    }

    data class DelinkedObjects(val count: Int) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Delinked $count object(s)"
    }

    data object UpdatedObjectSaleInfo : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Updated object sale info"
    }

    data class CreatedScriptInObject(
        val scriptName: String,
        val localId: Long,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Created script \"$scriptName\" in object #$localId"
    }

    data class DroppedItemIntoObject(
        val itemName: String,
        val localId: Long,
        val copied: Boolean,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = if (copied) {
            "Added \"$itemName\" to object #$localId"
        } else {
            "Moved \"$itemName\" to object #$localId"
        }
    }

    data class RequestedObjectItemPermissionUpdate(
        val itemName: String,
        val localId: Long,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Requested permission update for \"$itemName\" in object #$localId; verify refreshed contents"
    }

    data object ResetScript : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Reset script"
    }

    data class UpdatedBulkContentPermissions(
        val itemCount: Int,
        val primCount: Int,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Updated content permissions for $itemCount item(s) across $primCount prim(s)"
    }

    data object UpdatedObjectMetadata : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Updated object metadata"
    }

    data class ObjectPurchaseRequestSent(
        val objectName: String,
        val price: Int,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Purchase request sent for $objectName (L$$price)"
    }

    // --- Social, Offers, Friendship, Teleport & Conference ---

    data class AutoDeclinedInventoryOffer(
        val fromName: String,
        val reason: InventoryOfferAutoDeclineReason,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String {
            val reasonLabel = when (reason) {
                InventoryOfferAutoDeclineReason.BUSY -> "Busy"
                InventoryOfferAutoDeclineReason.DO_NOT_DISTURB -> "Do Not Disturb"
                InventoryOfferAutoDeclineReason.MUTED -> "Muted"
                InventoryOfferAutoDeclineReason.RLVA -> "RLVa"
            }
            return "Auto-declined inventory offer from $fromName while $reasonLabel"
        }

        override fun redactResidentNames(fallback: String): SystemChatReason = copy(fromName = fallback)
    }

    data class InventoryOfferedByResident(
        val fromName: String,
        val itemText: String,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "$fromName offered you an item: $itemText"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(fromName = fallback)
    }

    data class GroupInviteReceived(
        val fromName: String,
        val groupName: String,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "$fromName invited you to join group $groupName"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(fromName = fallback)
    }

    data class AutoAcceptedTeleportOffer(
        val fromName: String,
        val rlvaForced: Boolean,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = if (rlvaForced) {
            "Auto-accepted teleport offer from $fromName (RLVa)"
        } else {
            "Auto-accepted teleport offer from $fromName"
        }

        override fun redactResidentNames(fallback: String): SystemChatReason = copy(fromName = fallback)
    }

    data class AutoDeclinedTeleportOfferWhileBusy(val fromName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Auto-declined teleport offer from $fromName while Busy"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(fromName = fallback)
    }

    data class TeleportOfferReceived(
        val fromName: String,
        val message: String,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "$fromName offered you a teleport: $message"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(fromName = fallback)
    }

    data class AutoAcceptedTeleportRequestRlva(val fromName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Auto-accepted teleport request from $fromName (RLVa)"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(fromName = fallback)
    }

    data class TeleportRequestReceived(
        val fromName: String,
        val message: String,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "$fromName requested a teleport: $message"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(fromName = fallback)
    }

    data class FriendshipOfferAccepted(val fromName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "$fromName accepted your friendship offer"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(fromName = fallback)
    }

    data class FriendshipOfferDeclined(val fromName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "$fromName declined your friendship offer"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(fromName = fallback)
    }

    data class FriendshipOfferReceived(
        val fromName: String,
        val message: String,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "$fromName sent a friendship offer: $message"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(fromName = fallback)
    }

    data class ConferenceInviteReceived(
        val fromName: String,
        val conferenceTitle: String,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "$fromName invited you to conference $conferenceTitle"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(fromName = fallback, conferenceTitle = fallback)
    }

    data class ConferenceClosed(
        val conferenceTitle: String,
        val reason: String? = null,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String {
            val suffix = reason?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
            return "Conference \"$conferenceTitle\" closed$suffix"
        }

        override fun redactResidentNames(fallback: String): SystemChatReason = copy(conferenceTitle = fallback)
    }

    data object FriendRequestSent : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Friend request sent"
    }

    data object CallingCardOffered : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Calling card offered"
    }

    data class CallingCardOfferAccepted(val fromName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "$fromName accepted your calling card."
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(fromName = fallback)
    }

    data class CallingCardOfferDeclined(val fromName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "$fromName declined your calling card."
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(fromName = fallback)
    }

    data object TeleportOfferSent : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Teleport offer sent"
    }

    data object TeleportRequestSent : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Teleport request sent"
    }

    data class RemovedFriend(val friendName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Removed $friendName from Friends"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(friendName = fallback)
    }

    data class JoinedGroup(val groupName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Joined $groupName"
    }

    data object LeftGroup : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Left group"
    }

    data class FriendshipEnded(val residentName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Friendship with $residentName ended"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(residentName = fallback)
    }

    data class DeRezRejected(val action: DeRezActionKind) : SystemChatReason {
        override fun toDiagnosticEnglish(): String {
            val actionLabel = when (action) {
                DeRezActionKind.MOVE_TO_TRASH -> "move object to Trash"
                DeRezActionKind.RETURN_OBJECT -> "return object"
                DeRezActionKind.TAKE_OBJECT -> "take object"
                DeRezActionKind.DEREZ_OBJECT -> "derez object"
            }
            return "Could not $actionLabel: simulator rejected the request."
        }
    }

    // --- Map, Landmarks & Teleport ---

    data class HomeLocationSet(
        val regionName: String,
        val x: Int,
        val y: Int,
        val z: Int,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Home location set to $regionName ($x, $y, $z)"
    }

    data class CreatedLandmark(
        val name: String,
        val pinnedToFavorites: Boolean,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = if (pinnedToFavorites) {
            "Created landmark \"$name\" and pinned to Favorites"
        } else {
            "Created landmark \"$name\""
        }
    }

    data class TeleportingTo(
        val destinationName: String,
        val x: Int,
        val y: Int,
        val z: Int,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Teleporting to $destinationName ($x, $y, $z)"
    }

    // --- Combat, Environment, Estate, Terrain & Parcel ---

    data object UpdatedRegionCombatSettings : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Updated region combat settings via DispatchRegionInfo capability"
    }

    data class AppliedEepEnvironment(val toParcel: Boolean) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = if (toParcel) {
            "Applied EEP environment to parcel"
        } else {
            "Applied EEP environment to region"
        }
    }

    data class ResetEepEnvironment(val fromParcel: Boolean) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = if (fromParcel) {
            "Reset parcel EEP environment to region environment"
        } else {
            "Reset region EEP environment to default"
        }
    }

    data class RequestedSimWideObjectReturn(val targetId: UUID) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Requested sim-wide object return for $targetId"
    }

    data object UpdatedEstateSettings : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Updated estate settings via EstateChangeInfo capability"
    }

    data class RequestedEstateObjectReturnById(val taskId: UUID) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Requested return of estate object $taskId"
    }

    data class RequestedEstateObjectReturnByLocalId(val localId: Long) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Requested return of estate object #$localId"
    }

    data class SentEstateCommand(val method: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Sent estate command: $method"
    }

    data class SentParcelFreezeAction(
        val targetId: UUID,
        val unfreeze: Boolean,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = if (unfreeze) {
            "Sent parcel unfreeze for $targetId"
        } else {
            "Sent parcel freeze for $targetId"
        }
    }

    data class SentParcelEjectAction(
        val targetId: UUID,
        val banFromParcel: Boolean,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = if (banFromParcel) {
            "Sent parcel eject and ban for $targetId"
        } else {
            "Sent parcel eject for $targetId"
        }
    }

    data class SentParcelPurchaseRequest(
        val parcelName: String,
        val price: Int,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Sent parcel purchase request for \"$parcelName\" (L$ $price)"
    }

    data class BoughtParcelAccessPass(
        val parcelName: String,
        val price: Int,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Bought parcel access pass for \"$parcelName\" (L$ $price)"
    }

    data object SentParcelReclaimRequest : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Sent parcel reclaim request"
    }

    data class SentParcelReleaseRequest(val parcelName: String?) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Sent parcel release request for \"${parcelName?.takeIf { it.isNotBlank() } ?: "Parcel"}\""
    }

    data object DeededParcelToGroup : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Deeded parcel to group"
    }

    data class SentParcelBoundaryRequest(
        val isSubdivide: Boolean,
        val west: Int,
        val east: Int,
        val south: Int,
        val north: Int,
        val areaSqm: Int,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = if (isSubdivide) {
            "Sent parcel subdivide request ($west..${east}m, $south..${north}m, $areaSqm m²)"
        } else {
            "Sent parcel join request ($west..${east}m, $south..${north}m, $areaSqm m²)"
        }
    }

    data class UpdatedParcelSale(
        val parcelName: String,
        val price: Int,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Updated parcel sale for \"$parcelName\" (L$ $price)"
    }

    data class CanceledParcelSale(val parcelName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Canceled parcel sale for \"$parcelName\""
    }

    data object RequestedParcelObjectReturn : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Requested object return on parcel"
    }

    data class TerraformedLand(val action: TerraformAction) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Terraformed land (${action.label})"
    }

    data object RequestedTerrainUndo : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Requested undo for last terrain edit"
    }

    data object UpdatedRegionPbrTerrainMaterials : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Updated region PBR terrain materials via ModifyRegion capability"
    }

    // --- Script & Experience Permissions ---

    data class ScriptPermissionDecisionNotice(
        val action: ScriptPermissionActionKind,
        val permissions: String,
        val objectName: String?,
        val ownerName: String?,
        val requiresCaution: Boolean,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String {
            val prefix = if (requiresCaution) "[Script Security Audit] " else "[Script Permissions] "
            val verb = when (action) {
                ScriptPermissionActionKind.GRANTED -> "Granted"
                ScriptPermissionActionKind.DENIED -> "Denied"
                ScriptPermissionActionKind.IGNORED -> "Ignored"
            }
            val obj = objectName?.takeIf { it.isNotBlank() } ?: "Scripted Object"
            val owner = ownerName?.takeIf { it.isNotBlank() } ?: "Unknown"
            return "$prefix$verb $permissions for $obj (Owner: $owner)"
        }

        override fun redactResidentNames(fallback: String): SystemChatReason = if (!ownerName.isNullOrBlank()) copy(ownerName = fallback) else this
    }

    data class ExperiencePermissionDecisionNotice(
        val decision: ExperiencePermissionDecision,
        val experienceTitle: String,
        val objectName: String? = null,
        val ownerName: String? = null,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String {
            val action = when (decision) {
                ExperiencePermissionDecision.ALLOW -> "Allowed"
                ExperiencePermissionDecision.BLOCK -> "Blocked"
                ExperiencePermissionDecision.IGNORE -> "Ignored"
            }
            val details = buildList {
                objectName?.takeIf { it.isNotBlank() }?.let { add("Object: $it") }
                ownerName?.takeIf { it.isNotBlank() && it != "—" }?.let { add("Owner: $it") }
            }.joinToString(", ")
            val detailSuffix = if (details.isNotEmpty()) " ($details)" else ""
            return "[Experience Permissions] $action $experienceTitle$detailSuffix"
        }

        override fun redactResidentNames(fallback: String): SystemChatReason = if (!ownerName.isNullOrBlank() && ownerName != "—") copy(ownerName = fallback) else this
    }

    data class AgentExperienceActionNotice(
        val action: AgentExperienceAction,
        val experienceTitle: String,
        val ownerName: String? = null,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String {
            val verb = when (action) {
                AgentExperienceAction.ALLOW -> "Allowed"
                AgentExperienceAction.BLOCK -> "Blocked"
                AgentExperienceAction.FORGET -> "Forgot"
            }
            val ownerSuffix = ownerName?.takeIf { it.isNotBlank() }?.let { " (Owner: $it)" } ?: ""
            return "[Experience Permissions] $verb $experienceTitle$ownerSuffix"
        }

        override fun redactResidentNames(fallback: String): SystemChatReason = if (!ownerName.isNullOrBlank()) copy(ownerName = fallback) else this
    }

    data object ReleasedAllScriptControls : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "[Script Permissions] Released all script-captured controls"
    }

    // --- Gestures ---

    data class ActivatedGesture(val gestureName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Activated gesture \"$gestureName\""
    }

    data class CouldNotLoadGesture(val gestureName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Could not load gesture \"$gestureName\""
    }

    data class GesturePreview(val renderedText: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "[Gesture Preview] $renderedText"
    }

    // --- Groups & Group Admin ---

    data class ActiveGroupChanged(val groupLabel: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Active group: $groupLabel"
    }

    data class SentGroupNotice(val subject: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Sent group notice: $subject"
    }

    data class InvitedResidentToGroup(val targetName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Invited $targetName to group"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(targetName = fallback)
    }

    data class EjectedResidentFromGroup(val targetName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Ejected $targetName from group"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(targetName = fallback)
    }

    data class EjectedMembersFromGroup(val count: Int) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Ejected $count member(s) from group"
    }

    data class UpdatedGroupBanList(val bannedCount: Int) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Updated group ban list ($bannedCount banned)"
    }

    data class RemovedFromGroupBanList(val count: Int) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Removed $count resident(s) from group ban list"
    }

    data class CreatedGroupRole(val roleName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Created role \"$roleName\""
    }

    data class UpdatedGroupRole(val roleName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Updated role \"$roleName\""
    }

    data object DeletedGroupRole : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Deleted group role"
    }

    data object UpdatedGroupInfo : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Updated group info"
    }

    data class CreatedGroup(val groupName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Created group \"$groupName\""
    }

    data class UpdatedGroupLandContribution(val contributionSqm: Int) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Updated group land tier contribution to $contributionSqm m²"
    }

    // --- Inventory ---

    data object EmptiedFolder : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Emptied folder"
    }

    data class RezzingItem(val itemName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Rezzing $itemName…"
    }

    data class RestoringItemToLastPosition(val itemName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Restoring $itemName to last position…"
    }

    data class OfferedItemToResident(
        val itemName: String,
        val targetName: String,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Offered \"$itemName\" to $targetName"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(targetName = fallback)
    }

    data class OfferedFolderToResident(
        val folderName: String,
        val targetName: String,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Offered folder \"$folderName\" to $targetName"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(targetName = fallback)
    }

    // --- Mutes, Alerts & Web Links ---

    data class MutedTarget(val targetName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Muted $targetName"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(targetName = fallback)
    }

    data class UnmutedTarget(val targetName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Unmuted $targetName"
        override fun redactResidentNames(fallback: String): SystemChatReason = copy(targetName = fallback)
    }

    data class RegionRestartCancelledNotice(
        val regionName: String? = null,
        val serverMessage: String? = null,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String {
            val body = serverMessage?.takeIf { it.isNotBlank() }
                ?: if (!regionName.isNullOrBlank()) {
                    "$regionName restart has been canceled."
                } else {
                    "Region restart has been canceled."
                }
            return "[Simulator Alert] $body"
        }
    }

    data class RegionRestartingNotice(
        val regionName: String? = null,
        val countdownText: String? = null,
        val subtitle: String? = null,
        val serverMessage: String? = null,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String {
            val body = serverMessage?.takeIf { it.isNotBlank() }
                ?: when {
                    !regionName.isNullOrBlank() && !countdownText.isNullOrBlank() ->
                        "$regionName will restart in $countdownText."

                    !regionName.isNullOrBlank() ->
                        "$regionName is restarting."

                    !countdownText.isNullOrBlank() ->
                        "This region will restart in $countdownText."

                    else ->
                        "This region is restarting."
                }
            return if (!subtitle.isNullOrBlank()) {
                "[Simulator Alert · $subtitle] $body"
            } else {
                "[Simulator Alert] $body"
            }
        }
    }

    data class AlertNotice(
        val senderIsObject: Boolean,
        val subtitle: String? = null,
        val serverMessage: String,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String {
            val title = if (senderIsObject) "Object Alert" else "Simulator Alert"
            return if (!subtitle.isNullOrBlank()) {
                "[$title · $subtitle] $serverMessage"
            } else {
                "[$title] $serverMessage"
            }
        }
    }

    data class WebLinkNotice(
        val senderName: String?,
        val host: String? = null,
        val url: String,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String {
            val senderLabel = senderName?.takeIf { it.isNotBlank() } ?: "Scripted Object"
            return if (!host.isNullOrBlank()) {
                "[Web Link] $senderLabel sent a link ($host): $url"
            } else {
                "[Web Link] $senderLabel sent a link: $url"
            }
        }
    }

    // --- Payments ---

    data class PaymentFailed(val serverDetail: String? = null) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = serverDetail?.takeIf { it.isNotBlank() } ?: "L$ payment failed"
    }

    data class PaidLinden(
        val amount: Int,
        val targetName: String,
        val note: String? = null,
        val isResident: Boolean = false,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String {
            val noteSuffix = note?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
            return "Paid L$ $amount to $targetName$noteSuffix"
        }

        override fun redactResidentNames(fallback: String): SystemChatReason = if (isResident) copy(targetName = fallback) else this
    }

    // --- Wearable & Shape Saves ---

    data class SavedBodyShape(
        val shapeName: String? = null,
        val isNewShape: Boolean,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = if (isNewShape && !shapeName.isNullOrBlank()) {
            "Saved new Shape \"$shapeName\" and synced to grid"
        } else {
            "Saved and synced body shape to grid"
        }
    }

    data class SavedAndEquippedNewShape(val shapeName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Saved and equipped new shape \"$shapeName\""
    }

    data class SavedWearable(
        val wearableType: WearableType,
        val itemName: String,
    ) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Saved ${wearableType.label.lowercase()} \"$itemName\""
    }

    data class SavedCopyAndEquipped(val itemName: String) : SystemChatReason {
        override fun toDiagnosticEnglish(): String = "Saved copy \"$itemName\" and equipped it"
    }
}
