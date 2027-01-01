package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import app.linkpoint.core.model.AgentExperienceAction
import app.linkpoint.core.model.CharacterTestGender
import app.linkpoint.core.model.DeRezActionKind
import app.linkpoint.core.model.DetachBatchKind
import app.linkpoint.core.model.ExperiencePermissionDecision
import app.linkpoint.core.model.InventoryOfferAutoDeclineReason
import app.linkpoint.core.model.LibraryCopyActionKind
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.ScriptPermissionActionKind
import app.linkpoint.core.model.SystemChatReason
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.PresenceTransitionReason
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.util.Locale
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@StringRes
private fun CharacterTestGender.systemChatLabelRes(): Int = when (this) {
    CharacterTestGender.MALE -> UiComponentsR.string.core_syschat_gender_male
    CharacterTestGender.FEMALE -> UiComponentsR.string.core_syschat_gender_female
}

@StringRes
private fun PresenceStatus.systemChatLabelRes(): Int = when (this) {
    PresenceStatus.ONLINE -> UiComponentsR.string.core_syschat_presence_status_online
    PresenceStatus.AWAY -> UiComponentsR.string.core_syschat_presence_status_away
    PresenceStatus.BUSY -> UiComponentsR.string.core_syschat_presence_status_busy
}

private fun formatCoordinates(x: Int, y: Int, z: Int, locale: Locale): String = "${LocaleFormatters.formatInteger(x, locale)}, ${LocaleFormatters.formatInteger(y, locale)}, ${LocaleFormatters.formatInteger(z, locale)}"

private fun formatParcelBoundarySummary(
    west: Int,
    east: Int,
    south: Int,
    north: Int,
    areaSqm: Int,
    locale: Locale,
): String {
    val w = LocaleFormatters.formatInteger(west, locale)
    val e = LocaleFormatters.formatInteger(east, locale)
    val s = LocaleFormatters.formatInteger(south, locale)
    val n = LocaleFormatters.formatInteger(north, locale)
    val area = LocaleFormatters.formatInteger(areaSqm, locale)
    return "$w..${e}m, $s..${n}m, $area m²"
}

/**
 * Resolves a typed [SystemChatReason] into localized user-facing text using [context] and [locale].
 *
 * Uses an exhaustive `when (this)` without an `else` branch so adding a new [SystemChatReason]
 * variant in `:core` fails compilation until localized across all supported locales.
 * [SystemChatReason.RawServerNotice] returns its simulator-originated [text] verbatim.
 */
fun SystemChatReason.formatLocalized(
    context: Context,
    locale: Locale = context.resources.configuration.locales.get(0) ?: Locale.getDefault(),
): String = when (this) {
    is SystemChatReason.RawServerNotice -> text

    // --- Avatar Health & Animation Explorer ---

    is SystemChatReason.AvatarHealthStoppedAnimations ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.core_syschat_avatar_health_stopped_animations,
            count,
            listOf(count),
        ).resolve(context)

    is SystemChatReason.AvatarHealthStoppedAnimationsAndRevokedObjects ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.core_syschat_avatar_health_stopped_animations_revoked,
            animationCount,
            listOf(
                animationCount,
                LocalizedPluralSpec(
                    UiComponentsR.plurals.core_syschat_avatar_health_revoked_objects_part,
                    objectCount,
                    listOf(objectCount),
                ),
            ),
        ).resolve(context)

    is SystemChatReason.AnimationExplorerStoppedSingle ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_anim_explorer_stopped_single,
            listOf(animationId.toString()),
        ).resolve(context)

    is SystemChatReason.AnimationExplorerStoppedWithRevoke ->
        LocalizedStringSpec(
            if (revokedSource) {
                UiComponentsR.string.core_syschat_anim_explorer_stopped_revoked
            } else {
                UiComponentsR.string.core_syschat_anim_explorer_stopped_not_revoked
            },
            listOf(animationId.toString()),
        ).resolve(context)

    is SystemChatReason.AvatarHealthRequestedAttachmentResync ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.core_syschat_avatar_health_resync_attachments,
            count,
            listOf(count),
        ).resolve(context)

    SystemChatReason.AvatarHealthFullResetComplete ->
        context.getString(UiComponentsR.string.core_syschat_avatar_health_full_reset)

    is SystemChatReason.AvatarHealthCharacterTestNoStarter ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_avatar_health_char_test_no_starter,
            listOf(LocalizedStringSpec(gender.systemChatLabelRes())),
        ).resolve(context)

    is SystemChatReason.AvatarHealthCharacterTestBackupFailed -> {
        val cleanDetail = detail?.takeIf { it.isNotBlank() }
        if (cleanDetail != null) {
            LocalizedStringSpec(
                UiComponentsR.string.core_syschat_avatar_health_char_test_backup_failed_detail,
                listOf(LocalizedStringSpec(gender.systemChatLabelRes()), cleanDetail),
            ).resolve(context)
        } else {
            LocalizedStringSpec(
                UiComponentsR.string.core_syschat_avatar_health_char_test_backup_failed,
                listOf(LocalizedStringSpec(gender.systemChatLabelRes())),
            ).resolve(context)
        }
    }

    is SystemChatReason.AvatarHealthCharacterTestApplied -> {
        val cleanBackup = backupOutfitName?.takeIf { it.isNotBlank() }
        if (cleanBackup != null) {
            LocalizedStringSpec(
                UiComponentsR.string.core_syschat_avatar_health_char_test_applied_backup,
                listOf(LocalizedStringSpec(gender.systemChatLabelRes()), starterFolderName, cleanBackup),
            ).resolve(context)
        } else {
            LocalizedStringSpec(
                UiComponentsR.string.core_syschat_avatar_health_char_test_applied,
                listOf(LocalizedStringSpec(gender.systemChatLabelRes()), starterFolderName),
            ).resolve(context)
        }
    }

    is SystemChatReason.AvatarHealthCharacterTestBlockedByRlva ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_avatar_health_char_test_rlva,
            listOf(LocalizedStringSpec(gender.systemChatLabelRes()), rlvaReason),
        ).resolve(context)

    is SystemChatReason.AvatarHealthCharacterTestFailed ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_avatar_health_char_test_failed,
            listOf(LocalizedStringSpec(gender.systemChatLabelRes()), detail),
        ).resolve(context)

    // --- Presence ---

    is SystemChatReason.PresenceTransition -> {
        val statusSpec = LocalizedStringSpec(status.systemChatLabelRes())
        when (reason) {
            PresenceTransitionReason.MANUAL ->
                LocalizedStringSpec(UiComponentsR.string.core_syschat_presence_manual, listOf(statusSpec))

            PresenceTransitionReason.AUTO_AWAY_INACTIVITY ->
                LocalizedStringSpec(UiComponentsR.string.core_syschat_presence_auto_away, listOf(statusSpec))

            PresenceTransitionReason.AUTO_AWAY_BACKGROUND ->
                LocalizedStringSpec(UiComponentsR.string.core_syschat_presence_manual, listOf(statusSpec))

            PresenceTransitionReason.AUTO_RESTORE_ONLINE ->
                LocalizedStringSpec(UiComponentsR.string.core_syschat_presence_returned_activity, listOf(statusSpec))

            PresenceTransitionReason.AUTO_BUSY_OS_DND ->
                LocalizedStringSpec(
                    UiComponentsR.string.core_syschat_presence_manual,
                    listOf(LocalizedStringSpec(UiComponentsR.string.core_syschat_presence_status_dnd)),
                )
        }.resolve(context)
    }

    // --- Asset Uploads & Snapshots ---

    SystemChatReason.PostedSnapshotToProfileFeed ->
        context.getString(UiComponentsR.string.core_syschat_posted_snapshot_feed)

    SystemChatReason.SentSnapshotPostcard ->
        context.getString(UiComponentsR.string.core_syschat_sent_snapshot_postcard)

    is SystemChatReason.UploadedAsset ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_uploaded_asset,
            listOf(assetType, name),
        ).resolve(context)

    // --- Attachments, Wearables & Outfits ---

    is SystemChatReason.AlreadyLoadingLinkedItem ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_already_loading_linked_item, listOf(itemName)).resolve(context)

    is SystemChatReason.LoadingLinkedItem ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_loading_linked_item, listOf(itemName)).resolve(context)

    is SystemChatReason.AlreadyCopyingLibraryItem ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_already_copying_library_item, listOf(itemName)).resolve(context)

    is SystemChatReason.CopyingLibraryItem -> {
        val resId = when (action) {
            LibraryCopyActionKind.WEAR -> UiComponentsR.string.core_syschat_copying_library_item_wear
            LibraryCopyActionKind.ADD -> UiComponentsR.string.core_syschat_copying_library_item_add
            LibraryCopyActionKind.ATTACH -> UiComponentsR.string.core_syschat_copying_library_item_attach
            LibraryCopyActionKind.REZ -> UiComponentsR.string.core_syschat_copying_library_item_rez
        }
        LocalizedStringSpec(resId, listOf(itemName)).resolve(context)
    }

    is SystemChatReason.AttachingItem ->
        LocalizedStringSpec(
            if (add) UiComponentsR.string.core_syschat_adding_item else UiComponentsR.string.core_syschat_attaching_item,
            listOf(itemName),
        ).resolve(context)

    SystemChatReason.DetachedAttachment ->
        context.getString(UiComponentsR.string.core_syschat_detached_attachment)

    is SystemChatReason.DetachedBatch -> {
        val basePluralsRes = when (scope) {
            DetachBatchKind.ALL_ATTACHMENTS -> UiComponentsR.plurals.core_syschat_detached_attachments
            DetachBatchKind.BODY_ATTACHMENTS -> UiComponentsR.plurals.core_syschat_detached_body_attachments
            DetachBatchKind.HUDS -> UiComponentsR.plurals.core_syschat_detached_huds
        }
        val baseText = LocalizedPluralSpec(basePluralsRes, detachedCount, listOf(detachedCount)).resolve(context)
        val notes = buildList {
            if (skippedRlvaCount > 0) {
                add(
                    LocalizedPluralSpec(
                        UiComponentsR.plurals.core_syschat_locked_by_rlva_note,
                        skippedRlvaCount,
                        listOf(skippedRlvaCount),
                    ).resolve(context),
                )
            }
            if (skippedUnknownCount > 0) {
                add(
                    LocalizedPluralSpec(
                        UiComponentsR.plurals.core_syschat_unresolved_attachments_skipped_note,
                        skippedUnknownCount,
                        listOf(skippedUnknownCount),
                    ).resolve(context),
                )
            }
        }
        if (notes.isNotEmpty()) {
            context.getString(UiComponentsR.string.core_syschat_with_parenthetical_note, baseText, notes.joinToString(", "))
        } else {
            baseText
        }
    }

    is SystemChatReason.AttachingWorldObject ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_attaching_world_object, listOf(localId.toString())).resolve(context)

    is SystemChatReason.DroppingSceneObject ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_dropping_scene_object, listOf(localId.toString())).resolve(context)

    is SystemChatReason.DropRequestedForWornObject ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_drop_requested_worn_object, listOf(localId.toString())).resolve(context)

    is SystemChatReason.DetachingSceneObject ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_detaching_scene_object, listOf(localId.toString())).resolve(context)

    is SystemChatReason.DetachedWornObject ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_detached_worn_object, listOf(localId.toString())).resolve(context)

    is SystemChatReason.WearingItemInSlot ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_wearing_item_in_slot,
            listOf(itemName, LocalizedStringSpec(slot.labelRes())),
        ).resolve(context)

    is SystemChatReason.TookOffWearable ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_took_off_wearable, listOf(label)).resolve(context)

    is SystemChatReason.TookOffWearableSlotLayers ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.core_syschat_took_off_wearable_layers,
            count,
            listOf(count, LocalizedStringSpec(slot.labelRes())),
        ).resolve(context)

    is SystemChatReason.TookOffWearableSlot ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_took_off_wearable,
            listOf(LocalizedStringSpec(slot.labelRes())),
        ).resolve(context)

    is SystemChatReason.UpdatedWearableLayerOrder ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_updated_wearable_layer_order,
            listOf(LocalizedStringSpec(slot.labelRes())),
        ).resolve(context)

    is SystemChatReason.RemovedClothingItems -> {
        val baseText = LocalizedPluralSpec(
            UiComponentsR.plurals.core_syschat_removed_clothing_items,
            removedCount,
            listOf(removedCount),
        ).resolve(context)
        if (skippedRlvaCount > 0) {
            val rlvaNote = LocalizedPluralSpec(
                UiComponentsR.plurals.core_syschat_locked_by_rlva_note,
                skippedRlvaCount,
                listOf(skippedRlvaCount),
            ).resolve(context)
            context.getString(UiComponentsR.string.core_syschat_with_parenthetical_note, baseText, rlvaNote)
        } else {
            baseText
        }
    }

    is SystemChatReason.WearingFolderItems ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.core_syschat_wearing_folder_items,
            count,
            listOf(count, folderName),
        ).resolve(context)

    is SystemChatReason.CofSyncFailedForFolder ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_cof_sync_failed, listOf(folderName)).resolve(context)

    is SystemChatReason.CopiedLibraryOutfitAndApplied ->
        LocalizedPluralSpec(
            if (replace) {
                UiComponentsR.plurals.core_syschat_copied_library_outfit_wore
            } else {
                UiComponentsR.plurals.core_syschat_copied_library_outfit_added
            },
            itemCount,
            listOf(folderName, itemCount),
        ).resolve(context)

    is SystemChatReason.AppliedOutfit ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.core_syschat_applied_outfit,
            itemCount,
            listOf(folderName, itemCount),
        ).resolve(context)

    is SystemChatReason.AppliedOutfitShort ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_applied_outfit_short, listOf(folderName)).resolve(context)

    SystemChatReason.RequestedAppearanceRebake ->
        context.getString(UiComponentsR.string.core_syschat_requested_appearance_rebake)

    is SystemChatReason.FailedToSaveOutfit ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_failed_save_outfit, listOf(outfitName, detail)).resolve(context)

    is SystemChatReason.PartiallySavedOutfit ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_partially_saved_outfit,
            listOf(
                outfitName,
                LocaleFormatters.formatInteger(savedCount, locale),
                LocaleFormatters.formatInteger(failedCount, locale),
            ),
        ).resolve(context)

    is SystemChatReason.SavedOutfit -> {
        val notes = buildOutfitSkipNotes(context, skippedBrokenLinkCount, skippedLibraryItemCount)
        if (notes.isNotEmpty()) {
            LocalizedPluralSpec(
                UiComponentsR.plurals.core_syschat_saved_outfit_with_notes,
                savedCount,
                listOf(outfitName, savedCount, notes),
            ).resolve(context)
        } else {
            LocalizedPluralSpec(
                UiComponentsR.plurals.core_syschat_saved_outfit,
                savedCount,
                listOf(outfitName, savedCount),
            ).resolve(context)
        }
    }

    is SystemChatReason.UpdatedOutfit -> {
        val notes = buildOutfitSkipNotes(context, skippedBrokenLinkCount, skippedLibraryItemCount)
        if (notes.isNotEmpty()) {
            LocalizedPluralSpec(
                UiComponentsR.plurals.core_syschat_updated_outfit_with_notes,
                linkedCount,
                listOf(folderName, linkedCount, notes),
            ).resolve(context)
        } else {
            LocalizedPluralSpec(
                UiComponentsR.plurals.core_syschat_updated_outfit,
                linkedCount,
                listOf(folderName, linkedCount),
            ).resolve(context)
        }
    }

    is SystemChatReason.RemovedItemsFromOutfitFolder -> {
        val baseText = LocalizedPluralSpec(
            UiComponentsR.plurals.core_syschat_removed_items_from_folder,
            removedCount,
            listOf(removedCount, folderName),
        ).resolve(context)
        if (skippedRlvaCount > 0) {
            val rlvaNote = LocalizedPluralSpec(
                UiComponentsR.plurals.core_syschat_locked_by_rlva_note,
                skippedRlvaCount,
                listOf(skippedRlvaCount),
            ).resolve(context)
            context.getString(UiComponentsR.string.core_syschat_with_parenthetical_note, baseText, rlvaNote)
        } else {
            baseText
        }
    }

    SystemChatReason.RenamedFolder ->
        context.getString(UiComponentsR.string.core_syschat_renamed_folder)

    SystemChatReason.DeletedFolder ->
        context.getString(UiComponentsR.string.core_syschat_deleted_folder)

    is SystemChatReason.RezzedItemInWorld ->
        LocalizedStringSpec(
            if (atTargetPosition) {
                UiComponentsR.string.core_syschat_rezzed_item_world
            } else {
                UiComponentsR.string.core_syschat_rezzed_item_front
            },
            listOf(itemName),
        ).resolve(context)

    is SystemChatReason.RestoredItemToLastPosition ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_restored_item_last_pos, listOf(itemName)).resolve(context)

    // --- Autopilot & Movement ---

    is SystemChatReason.FollowingResident ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_following_resident, listOf(targetName)).resolve(context)

    is SystemChatReason.AutoPilotWalkingTo ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_autopilot_walking_to, listOf(destinationLabel)).resolve(context)

    is SystemChatReason.TargetNoLongerNearby ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_target_no_longer_nearby, listOf(targetLabel)).resolve(context)

    is SystemChatReason.AutoPilotArrivedAt ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_autopilot_arrived_at, listOf(destinationLabel)).resolve(context)

    is SystemChatReason.AutoPilotUnableToReach ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_autopilot_unable_to_reach, listOf(destinationLabel)).resolve(context)

    // --- Profile, Picks, Classifieds & Notes ---

    SystemChatReason.UpdatedResidentProfile ->
        context.getString(UiComponentsR.string.core_syschat_updated_resident_profile)

    is SystemChatReason.SavedPick -> {
        val label = pickName?.takeIf { it.isNotBlank() } ?: context.getString(UiComponentsR.string.core_syschat_default_pick_name)
        context.getString(UiComponentsR.string.core_syschat_saved_pick, label)
    }

    SystemChatReason.DeletedPick ->
        context.getString(UiComponentsR.string.core_syschat_deleted_pick)

    is SystemChatReason.PublishedClassified -> {
        val label = classifiedName?.takeIf { it.isNotBlank() } ?: context.getString(UiComponentsR.string.core_syschat_default_classified_name)
        context.getString(UiComponentsR.string.core_syschat_published_classified, label)
    }

    SystemChatReason.DeletedClassified ->
        context.getString(UiComponentsR.string.core_syschat_deleted_classified)

    SystemChatReason.SavedPrivateResidentNotes ->
        context.getString(UiComponentsR.string.core_syschat_saved_private_notes)

    // --- Build Studio, Objects & Scripts ---

    is SystemChatReason.RezzedPrimPreset ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_rezzed_object,
            listOf(LocalizedStringSpec(preset.labelRes())),
        ).resolve(context)

    is SystemChatReason.RezzedSkyPlatform ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_rezzed_sky_platform, listOf(widthText)).resolve(context)

    is SystemChatReason.RezzedFoliage ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_rezzed_object, listOf(speciesName)).resolve(context)

    is SystemChatReason.DuplicatedObjects ->
        if (count == 1 && singleLocalId != null) {
            LocalizedStringSpec(
                UiComponentsR.string.core_syschat_duplicated_single_object,
                listOf(singleLocalId.toString()),
            ).resolve(context)
        } else {
            LocalizedPluralSpec(
                UiComponentsR.plurals.core_syschat_duplicated_objects,
                count,
                listOf(count),
            ).resolve(context)
        }

    is SystemChatReason.CopiedObjectsOntoSurface ->
        if (count == 1 && singleLocalId != null) {
            LocalizedStringSpec(
                UiComponentsR.string.core_syschat_copied_single_object_surface,
                listOf(singleLocalId.toString()),
            ).resolve(context)
        } else {
            LocalizedPluralSpec(
                UiComponentsR.plurals.core_syschat_copied_objects_surface,
                count,
                listOf(count),
            ).resolve(context)
        }

    is SystemChatReason.LinkedObjects ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.core_syschat_linked_objects,
            count,
            listOf(count, rootLocalId.toString()),
        ).resolve(context)

    is SystemChatReason.DelinkedObjects ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.core_syschat_delinked_objects,
            count,
            listOf(count),
        ).resolve(context)

    SystemChatReason.UpdatedObjectSaleInfo ->
        context.getString(UiComponentsR.string.core_syschat_updated_object_sale_info)

    is SystemChatReason.CreatedScriptInObject ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_created_script_in_object,
            listOf(scriptName, localId.toString()),
        ).resolve(context)

    is SystemChatReason.DroppedItemIntoObject ->
        LocalizedStringSpec(
            if (copied) {
                UiComponentsR.string.core_syschat_added_item_to_object
            } else {
                UiComponentsR.string.core_syschat_moved_item_to_object
            },
            listOf(itemName, localId.toString()),
        ).resolve(context)

    is SystemChatReason.RequestedObjectItemPermissionUpdate ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_requested_object_item_perm_update,
            listOf(itemName, localId.toString()),
        ).resolve(context)

    SystemChatReason.ResetScript ->
        context.getString(UiComponentsR.string.core_syschat_reset_script)

    is SystemChatReason.UpdatedBulkContentPermissions ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.core_syschat_updated_bulk_content_perms,
            itemCount,
            listOf(
                itemCount,
                LocalizedPluralSpec(
                    UiComponentsR.plurals.core_syschat_prims_count_part,
                    primCount,
                    listOf(primCount),
                ),
            ),
        ).resolve(context)

    SystemChatReason.UpdatedObjectMetadata ->
        context.getString(UiComponentsR.string.core_syschat_updated_object_metadata)

    is SystemChatReason.ObjectPurchaseRequestSent ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_object_purchase_sent,
            listOf(objectName, LocaleFormatters.formatLinden(price, locale = locale)),
        ).resolve(context)

    // --- Social, Offers, Friendship, Teleport & Conference ---

    is SystemChatReason.AutoDeclinedInventoryOffer -> {
        val resId = when (reason) {
            InventoryOfferAutoDeclineReason.BUSY -> UiComponentsR.string.core_syschat_auto_declined_inv_offer_busy
            InventoryOfferAutoDeclineReason.DO_NOT_DISTURB -> UiComponentsR.string.core_syschat_auto_declined_inv_offer_dnd
            InventoryOfferAutoDeclineReason.MUTED -> UiComponentsR.string.core_syschat_auto_declined_inv_offer_muted
            InventoryOfferAutoDeclineReason.RLVA -> UiComponentsR.string.core_syschat_auto_declined_inv_offer_rlva
        }
        LocalizedStringSpec(resId, listOf(fromName)).resolve(context)
    }

    is SystemChatReason.InventoryOfferedByResident ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_inventory_offered, listOf(fromName, itemText)).resolve(context)

    is SystemChatReason.GroupInviteReceived ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_group_invite_received, listOf(fromName, groupName)).resolve(context)

    is SystemChatReason.AutoAcceptedTeleportOffer ->
        LocalizedStringSpec(
            if (rlvaForced) {
                UiComponentsR.string.core_syschat_auto_accepted_tp_offer_rlva
            } else {
                UiComponentsR.string.core_syschat_auto_accepted_tp_offer
            },
            listOf(fromName),
        ).resolve(context)

    is SystemChatReason.AutoDeclinedTeleportOfferWhileBusy ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_auto_declined_tp_offer_busy, listOf(fromName)).resolve(context)

    is SystemChatReason.TeleportOfferReceived ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_tp_offer_received, listOf(fromName, message)).resolve(context)

    is SystemChatReason.AutoAcceptedTeleportRequestRlva ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_auto_accepted_tp_request_rlva, listOf(fromName)).resolve(context)

    is SystemChatReason.TeleportRequestReceived ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_tp_request_received, listOf(fromName, message)).resolve(context)

    is SystemChatReason.FriendshipOfferAccepted ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_friendship_accepted, listOf(fromName)).resolve(context)

    is SystemChatReason.FriendshipOfferDeclined ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_friendship_declined, listOf(fromName)).resolve(context)

    is SystemChatReason.FriendshipOfferReceived ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_friendship_offer_received, listOf(fromName, message)).resolve(context)

    is SystemChatReason.ConferenceInviteReceived ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_conference_invite_received, listOf(fromName, conferenceTitle)).resolve(context)

    is SystemChatReason.ConferenceClosed -> {
        val cleanReason = reason?.takeIf { it.isNotBlank() }
        if (cleanReason != null) {
            LocalizedStringSpec(
                UiComponentsR.string.core_syschat_conference_closed_reason,
                listOf(conferenceTitle, cleanReason),
            ).resolve(context)
        } else {
            LocalizedStringSpec(
                UiComponentsR.string.core_syschat_conference_closed,
                listOf(conferenceTitle),
            ).resolve(context)
        }
    }

    SystemChatReason.FriendRequestSent ->
        context.getString(UiComponentsR.string.core_syschat_friend_request_sent)

    SystemChatReason.CallingCardOffered ->
        context.getString(UiComponentsR.string.core_syschat_calling_card_offered)

    is SystemChatReason.CallingCardOfferAccepted ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_calling_card_accepted, listOf(fromName)).resolve(context)

    is SystemChatReason.CallingCardOfferDeclined ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_calling_card_declined, listOf(fromName)).resolve(context)

    SystemChatReason.TeleportOfferSent ->
        context.getString(UiComponentsR.string.core_syschat_tp_offer_sent)

    SystemChatReason.TeleportRequestSent ->
        context.getString(UiComponentsR.string.core_syschat_tp_request_sent)

    is SystemChatReason.RemovedFriend ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_removed_friend, listOf(friendName)).resolve(context)

    is SystemChatReason.JoinedGroup ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_joined_group, listOf(groupName)).resolve(context)

    SystemChatReason.LeftGroup ->
        context.getString(UiComponentsR.string.core_syschat_left_group)

    is SystemChatReason.FriendshipEnded ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_friendship_ended, listOf(residentName)).resolve(context)

    is SystemChatReason.DeRezRejected -> {
        val resId = when (action) {
            DeRezActionKind.MOVE_TO_TRASH -> UiComponentsR.string.core_syschat_derez_rejected_trash
            DeRezActionKind.RETURN_OBJECT -> UiComponentsR.string.core_syschat_derez_rejected_return
            DeRezActionKind.TAKE_OBJECT -> UiComponentsR.string.core_syschat_derez_rejected_take
            DeRezActionKind.DEREZ_OBJECT -> UiComponentsR.string.core_syschat_derez_rejected_generic
        }
        context.getString(resId)
    }

    // --- Map, Landmarks & Teleport ---

    is SystemChatReason.HomeLocationSet ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_home_location_set,
            listOf(regionName, formatCoordinates(x, y, z, locale)),
        ).resolve(context)

    is SystemChatReason.CreatedLandmark ->
        LocalizedStringSpec(
            if (pinnedToFavorites) {
                UiComponentsR.string.core_syschat_created_landmark_pinned
            } else {
                UiComponentsR.string.core_syschat_created_landmark
            },
            listOf(name),
        ).resolve(context)

    is SystemChatReason.TeleportingTo ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_teleporting_to,
            listOf(destinationName, formatCoordinates(x, y, z, locale)),
        ).resolve(context)

    // --- Combat, Environment, Estate, Terrain & Parcel ---

    SystemChatReason.UpdatedRegionCombatSettings ->
        context.getString(UiComponentsR.string.core_syschat_updated_region_combat)

    is SystemChatReason.AppliedEepEnvironment ->
        context.getString(
            if (toParcel) {
                UiComponentsR.string.core_syschat_applied_eep_parcel
            } else {
                UiComponentsR.string.core_syschat_applied_eep_region
            },
        )

    is SystemChatReason.ResetEepEnvironment ->
        context.getString(
            if (fromParcel) {
                UiComponentsR.string.core_syschat_reset_eep_parcel
            } else {
                UiComponentsR.string.core_syschat_reset_eep_region
            },
        )

    is SystemChatReason.RequestedSimWideObjectReturn ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_requested_sim_wide_return, listOf(targetId.toString())).resolve(context)

    SystemChatReason.UpdatedEstateSettings ->
        context.getString(UiComponentsR.string.core_syschat_updated_estate_settings)

    is SystemChatReason.RequestedEstateObjectReturnById ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_requested_estate_return_id, listOf(taskId.toString())).resolve(context)

    is SystemChatReason.RequestedEstateObjectReturnByLocalId ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_requested_estate_return_local, listOf(localId.toString())).resolve(context)

    is SystemChatReason.SentEstateCommand ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_sent_estate_command, listOf(method)).resolve(context)

    is SystemChatReason.SentParcelFreezeAction ->
        LocalizedStringSpec(
            if (unfreeze) {
                UiComponentsR.string.core_syschat_sent_parcel_unfreeze
            } else {
                UiComponentsR.string.core_syschat_sent_parcel_freeze
            },
            listOf(targetId.toString()),
        ).resolve(context)

    is SystemChatReason.SentParcelEjectAction ->
        LocalizedStringSpec(
            if (banFromParcel) {
                UiComponentsR.string.core_syschat_sent_parcel_eject_ban
            } else {
                UiComponentsR.string.core_syschat_sent_parcel_eject
            },
            listOf(targetId.toString()),
        ).resolve(context)

    is SystemChatReason.SentParcelPurchaseRequest ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_sent_parcel_purchase,
            listOf(parcelName, LocaleFormatters.formatLinden(price, locale = locale)),
        ).resolve(context)

    is SystemChatReason.BoughtParcelAccessPass ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_bought_parcel_access_pass,
            listOf(parcelName, LocaleFormatters.formatLinden(price, locale = locale)),
        ).resolve(context)

    SystemChatReason.SentParcelReclaimRequest ->
        context.getString(UiComponentsR.string.core_syschat_sent_parcel_reclaim)

    is SystemChatReason.SentParcelReleaseRequest -> {
        val label = parcelName?.takeIf { it.isNotBlank() } ?: context.getString(UiComponentsR.string.core_syschat_default_parcel_name)
        context.getString(UiComponentsR.string.core_syschat_sent_parcel_release, label)
    }

    SystemChatReason.DeededParcelToGroup ->
        context.getString(UiComponentsR.string.core_syschat_deeded_parcel_to_group)

    is SystemChatReason.SentParcelBoundaryRequest ->
        LocalizedStringSpec(
            if (isSubdivide) {
                UiComponentsR.string.core_syschat_sent_parcel_subdivide
            } else {
                UiComponentsR.string.core_syschat_sent_parcel_join
            },
            listOf(formatParcelBoundarySummary(west, east, south, north, areaSqm, locale)),
        ).resolve(context)

    is SystemChatReason.UpdatedParcelSale ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_updated_parcel_sale,
            listOf(parcelName, LocaleFormatters.formatLinden(price, locale = locale)),
        ).resolve(context)

    is SystemChatReason.CanceledParcelSale ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_canceled_parcel_sale, listOf(parcelName)).resolve(context)

    SystemChatReason.RequestedParcelObjectReturn ->
        context.getString(UiComponentsR.string.core_syschat_requested_parcel_object_return)

    is SystemChatReason.TerraformedLand ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_terraformed_land,
            listOf(LocalizedStringSpec(action.labelRes())),
        ).resolve(context)

    SystemChatReason.RequestedTerrainUndo ->
        context.getString(UiComponentsR.string.core_syschat_requested_terrain_undo)

    SystemChatReason.UpdatedRegionPbrTerrainMaterials ->
        context.getString(UiComponentsR.string.core_syschat_updated_pbr_terrain)

    // --- Script & Experience Permissions ---

    is SystemChatReason.ScriptPermissionDecisionNotice -> {
        val resId = when {
            requiresCaution && action == ScriptPermissionActionKind.GRANTED -> UiComponentsR.string.core_syschat_script_audit_granted
            requiresCaution && action == ScriptPermissionActionKind.DENIED -> UiComponentsR.string.core_syschat_script_audit_denied
            requiresCaution -> UiComponentsR.string.core_syschat_script_audit_ignored
            action == ScriptPermissionActionKind.GRANTED -> UiComponentsR.string.core_syschat_script_perm_granted
            action == ScriptPermissionActionKind.DENIED -> UiComponentsR.string.core_syschat_script_perm_denied
            else -> UiComponentsR.string.core_syschat_script_perm_ignored
        }
        val objLabel = objectName?.takeIf { it.isNotBlank() }
            ?: context.getString(UiComponentsR.string.core_syschat_default_scripted_object)
        val ownerLabel = ownerName?.takeIf { it.isNotBlank() }
            ?: context.getString(UiComponentsR.string.core_syschat_default_unknown_owner)
        context.getString(resId, permissions, objLabel, ownerLabel)
    }

    is SystemChatReason.ExperiencePermissionDecisionNotice -> {
        val baseResId = when (decision) {
            ExperiencePermissionDecision.ALLOW -> UiComponentsR.string.core_syschat_exp_perm_allowed
            ExperiencePermissionDecision.BLOCK -> UiComponentsR.string.core_syschat_exp_perm_blocked
            ExperiencePermissionDecision.IGNORE -> UiComponentsR.string.core_syschat_exp_perm_ignored
        }
        val baseText = context.getString(baseResId, experienceTitle)
        val details = buildList {
            objectName?.takeIf { it.isNotBlank() }?.let {
                add(context.getString(UiComponentsR.string.core_syschat_exp_perm_object_detail, it))
            }
            ownerName?.takeIf { it.isNotBlank() && it != "—" }?.let {
                add(context.getString(UiComponentsR.string.core_syschat_exp_perm_owner_detail, it))
            }
        }
        if (details.isNotEmpty()) {
            context.getString(UiComponentsR.string.core_syschat_with_parenthetical_note, baseText, details.joinToString(", "))
        } else {
            baseText
        }
    }

    is SystemChatReason.AgentExperienceActionNotice -> {
        val baseResId = when (action) {
            AgentExperienceAction.ALLOW -> UiComponentsR.string.core_syschat_exp_perm_allowed
            AgentExperienceAction.BLOCK -> UiComponentsR.string.core_syschat_exp_perm_blocked
            AgentExperienceAction.FORGET -> UiComponentsR.string.core_syschat_exp_perm_forgot
        }
        val baseText = context.getString(baseResId, experienceTitle)
        val cleanOwner = ownerName?.takeIf { it.isNotBlank() }
        if (cleanOwner != null) {
            val ownerDetail = context.getString(UiComponentsR.string.core_syschat_exp_perm_owner_detail, cleanOwner)
            context.getString(UiComponentsR.string.core_syschat_with_parenthetical_note, baseText, ownerDetail)
        } else {
            baseText
        }
    }

    SystemChatReason.ReleasedAllScriptControls ->
        context.getString(UiComponentsR.string.core_syschat_released_script_controls)

    // --- Gestures ---

    is SystemChatReason.ActivatedGesture ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_activated_gesture, listOf(gestureName)).resolve(context)

    is SystemChatReason.CouldNotLoadGesture ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_could_not_load_gesture, listOf(gestureName)).resolve(context)

    is SystemChatReason.GesturePreview ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_gesture_preview, listOf(renderedText)).resolve(context)

    // --- Groups & Group Admin ---

    is SystemChatReason.ActiveGroupChanged ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_active_group_changed, listOf(groupLabel)).resolve(context)

    is SystemChatReason.SentGroupNotice ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_sent_group_notice, listOf(subject)).resolve(context)

    is SystemChatReason.InvitedResidentToGroup ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_invited_resident_group, listOf(targetName)).resolve(context)

    is SystemChatReason.EjectedResidentFromGroup ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_ejected_resident_group, listOf(targetName)).resolve(context)

    is SystemChatReason.EjectedMembersFromGroup ->
        LocalizedPluralSpec(UiComponentsR.plurals.core_syschat_ejected_group_members, count, listOf(count)).resolve(context)

    is SystemChatReason.UpdatedGroupBanList ->
        LocalizedPluralSpec(UiComponentsR.plurals.core_syschat_updated_group_ban_list, bannedCount, listOf(bannedCount)).resolve(context)

    is SystemChatReason.RemovedFromGroupBanList ->
        LocalizedPluralSpec(UiComponentsR.plurals.core_syschat_removed_group_ban_list, count, listOf(count)).resolve(context)

    is SystemChatReason.CreatedGroupRole ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_created_group_role, listOf(roleName)).resolve(context)

    is SystemChatReason.UpdatedGroupRole ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_updated_group_role, listOf(roleName)).resolve(context)

    SystemChatReason.DeletedGroupRole ->
        context.getString(UiComponentsR.string.core_syschat_deleted_group_role)

    SystemChatReason.UpdatedGroupInfo ->
        context.getString(UiComponentsR.string.core_syschat_updated_group_info)

    is SystemChatReason.CreatedGroup ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_created_group, listOf(groupName)).resolve(context)

    is SystemChatReason.UpdatedGroupLandContribution ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_updated_group_land_contribution,
            listOf(LocaleFormatters.formatInteger(contributionSqm, locale)),
        ).resolve(context)

    // --- Inventory ---

    SystemChatReason.EmptiedFolder ->
        context.getString(UiComponentsR.string.core_syschat_emptied_folder)

    is SystemChatReason.RezzingItem ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_rezzing_item, listOf(itemName)).resolve(context)

    is SystemChatReason.RestoringItemToLastPosition ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_restoring_item_last_pos, listOf(itemName)).resolve(context)

    is SystemChatReason.OfferedItemToResident ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_offered_item_resident, listOf(itemName, targetName)).resolve(context)

    is SystemChatReason.OfferedFolderToResident ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_offered_folder_resident, listOf(folderName, targetName)).resolve(context)

    // --- Mutes, Alerts & Web Links ---

    is SystemChatReason.MutedTarget ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_muted_target, listOf(targetName)).resolve(context)

    is SystemChatReason.UnmutedTarget ->
        LocalizedStringSpec(UiComponentsR.string.core_syschat_unmuted_target, listOf(targetName)).resolve(context)

    is SystemChatReason.RegionRestartCancelledNotice -> {
        val body = serverMessage?.takeIf { it.isNotBlank() }
            ?: if (!regionName.isNullOrBlank()) {
                context.getString(UiComponentsR.string.core_syschat_region_restart_canceled_named, regionName)
            } else {
                context.getString(UiComponentsR.string.core_syschat_region_restart_canceled)
            }
        context.getString(UiComponentsR.string.core_syschat_sim_alert_prefix, body)
    }

    is SystemChatReason.RegionRestartingNotice -> {
        val body = serverMessage?.takeIf { it.isNotBlank() }
            ?: when {
                !regionName.isNullOrBlank() && !countdownText.isNullOrBlank() ->
                    context.getString(UiComponentsR.string.core_syschat_region_restarting_named_countdown, regionName, countdownText)

                !regionName.isNullOrBlank() ->
                    context.getString(UiComponentsR.string.core_syschat_region_restarting_named, regionName)

                !countdownText.isNullOrBlank() ->
                    context.getString(UiComponentsR.string.core_syschat_region_restarting_countdown, countdownText)

                else ->
                    context.getString(UiComponentsR.string.core_syschat_region_restarting)
            }
        val cleanSubtitle = subtitle?.takeIf { it.isNotBlank() }
        if (cleanSubtitle != null) {
            context.getString(UiComponentsR.string.core_syschat_sim_alert_subtitle_prefix, cleanSubtitle, body)
        } else {
            context.getString(UiComponentsR.string.core_syschat_sim_alert_prefix, body)
        }
    }

    is SystemChatReason.AlertNotice -> {
        val cleanSubtitle = subtitle?.takeIf { it.isNotBlank() }
        when {
            senderIsObject && cleanSubtitle != null ->
                context.getString(UiComponentsR.string.core_syschat_obj_alert_subtitle_prefix, cleanSubtitle, serverMessage)

            senderIsObject ->
                context.getString(UiComponentsR.string.core_syschat_obj_alert_prefix, serverMessage)

            cleanSubtitle != null ->
                context.getString(UiComponentsR.string.core_syschat_sim_alert_subtitle_prefix, cleanSubtitle, serverMessage)

            else ->
                context.getString(UiComponentsR.string.core_syschat_sim_alert_prefix, serverMessage)
        }
    }

    is SystemChatReason.WebLinkNotice -> {
        val senderLabel = senderName?.takeIf { it.isNotBlank() }
            ?: context.getString(UiComponentsR.string.core_syschat_default_scripted_object)
        val cleanHost = host?.takeIf { it.isNotBlank() }
        if (cleanHost != null) {
            context.getString(UiComponentsR.string.core_syschat_web_link_host, senderLabel, cleanHost, url)
        } else {
            context.getString(UiComponentsR.string.core_syschat_web_link, senderLabel, url)
        }
    }

    // --- Payments ---

    is SystemChatReason.PaymentFailed ->
        serverDetail?.takeIf { it.isNotBlank() } ?: context.getString(UiComponentsR.string.core_syschat_payment_failed)

    is SystemChatReason.PaidLinden -> {
        val formattedAmount = LocaleFormatters.formatLinden(amount, locale = locale)
        val cleanNote = note?.takeIf { it.isNotBlank() }
        if (cleanNote != null) {
            context.getString(UiComponentsR.string.core_syschat_paid_linden_note, formattedAmount, targetName, cleanNote)
        } else {
            context.getString(UiComponentsR.string.core_syschat_paid_linden, formattedAmount, targetName)
        }
    }

    // --- Wearable & Shape Saves ---

    is SystemChatReason.SavedBodyShape ->
        if (isNewShape && !shapeName.isNullOrBlank()) {
            context.getString(UiComponentsR.string.core_syschat_saved_new_shape, shapeName)
        } else {
            context.getString(UiComponentsR.string.core_syschat_saved_body_shape)
        }

    is SystemChatReason.SavedAndEquippedNewShape ->
        context.getString(UiComponentsR.string.core_syschat_saved_equipped_new_shape, shapeName)

    is SystemChatReason.SavedWearable ->
        LocalizedStringSpec(
            UiComponentsR.string.core_syschat_saved_wearable,
            listOf(LocalizedStringSpec(wearableType.labelRes()), itemName),
        ).resolve(context)

    is SystemChatReason.SavedCopyAndEquipped ->
        context.getString(UiComponentsR.string.core_syschat_saved_copy_equipped, itemName)
}

private fun buildOutfitSkipNotes(
    context: Context,
    skippedBrokenLinkCount: Int,
    skippedLibraryItemCount: Int,
): String = buildList {
    if (skippedBrokenLinkCount > 0) {
        add(
            LocalizedPluralSpec(
                UiComponentsR.plurals.core_syschat_skipped_broken_links_note,
                skippedBrokenLinkCount,
                listOf(skippedBrokenLinkCount),
            ).resolve(context),
        )
    }
    if (skippedLibraryItemCount > 0) {
        add(
            LocalizedPluralSpec(
                UiComponentsR.plurals.core_syschat_skipped_library_items_note,
                skippedLibraryItemCount,
                listOf(skippedLibraryItemCount),
            ).resolve(context),
        )
    }
}.joinToString(" ")

/** Composable wrapper for [formatLocalized] that recomposes on live per-app locale changes. */
@Composable
fun SystemChatReason.formatLocalized(): String {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val activeLocale = remember(configuration) {
        configuration.locales.get(0) ?: Locale.getDefault()
    }
    return remember(this, context, activeLocale) {
        formatLocalized(context, activeLocale)
    }
}

/**
 * Formats an [OutfitActionResult.Success] banner message using its typed [SystemChatReason] when
 * available, falling back to [detail] or [fallback].
 */
fun OutfitActionResult.Success.formatLocalizedDetail(
    context: Context,
    fallback: String,
    locale: Locale = context.resources.configuration.locales.get(0) ?: Locale.getDefault(),
): String = systemReason?.formatLocalized(context, locale)
    ?: detail?.takeIf { it.isNotBlank() }
    ?: fallback
