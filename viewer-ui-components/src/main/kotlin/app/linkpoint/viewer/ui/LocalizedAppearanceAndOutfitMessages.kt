package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import app.linkpoint.core.AvatarHealthActionResult
import app.linkpoint.core.AvatarHealthOutcome
import app.linkpoint.core.model.AppearanceBakeStage
import app.linkpoint.core.model.AppearanceSyncFailureReason
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AppearanceSyncSuccessReason
import app.linkpoint.core.model.AppearanceUploadStage
import app.linkpoint.core.model.CharacterTestGender
import app.linkpoint.core.model.SaveOutfitResult
import app.linkpoint.core.tools.LinkResult
import app.linkpoint.core.tools.LinkValidationError
import app.linkpoint.viewer.host.ViewerResourceBridge
private fun AppearanceUploadStage.toSpec(): LocalizedMessageSpec = when (this) {
    AppearanceUploadStage.UploadingShape ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_upload_shape", "Uploading shape to grid…"))

    AppearanceUploadStage.SavingNewShape ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_save_new_shape", "Saving new shape to inventory…"))

    is AppearanceUploadStage.UploadingWearable ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("core_appearance_upload_wearable", "Uploading %1\$s…"),
            listOf(LocalizedStringSpec(wearableType.labelRes())),
        )

    is AppearanceUploadStage.SavingNewWearable ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("core_appearance_save_new_wearable", "Saving new %1\$s…"),
            listOf(LocalizedStringSpec(wearableType.labelRes())),
        )
}

private fun AppearanceBakeStage.toSpec(): LocalizedMessageSpec = when (this) {
    AppearanceBakeStage.REQUESTING_GRID_BAKE ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_bake_requesting", "Requesting grid appearance bake…"))

    AppearanceBakeStage.SYNCING_BODY_SHAPE ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_bake_syncing_shape", "Syncing body shape with grid…"))

    AppearanceBakeStage.BAKING_APPEARANCE ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_bake_in_progress", "Baking appearance…"))
}

private fun AppearanceSyncSuccessReason.toSpec(): LocalizedMessageSpec = when (this) {
    AppearanceSyncSuccessReason.SyncedToGrid ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_success_synced_to_grid", "Appearance synced to grid"))

    AppearanceSyncSuccessReason.BakedOnGrid ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_success_baked_on_grid", "Appearance baked on grid"))

    AppearanceSyncSuccessReason.SyncedBodyShape ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_success_synced_body_shape", "Body shape synced to grid"))

    AppearanceSyncSuccessReason.SavedAndSyncedShape ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_success_saved_and_synced_shape", "Shape saved and synced to grid"))

    is AppearanceSyncSuccessReason.SavedNewShapeBaked ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_success_saved_new_shape_baked", "Saved new shape '%1\$s' and baked on grid"), listOf(shapeName))

    is AppearanceSyncSuccessReason.SavedNewShapeSynced ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_success_saved_new_shape_synced", "Saved new shape '%1\$s' and synced to grid"), listOf(shapeName))

    is AppearanceSyncSuccessReason.SavedBodyShape ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_success_saved_body_shape", "Body shape '%1\$s' saved and synced to grid"), listOf(shapeName))

    is AppearanceSyncSuccessReason.SavedAndEquippedNewShape ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_success_saved_and_equipped_new_shape", "Saved and equipped new shape '%1\$s'"), listOf(shapeName))

    is AppearanceSyncSuccessReason.SavedWearable ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("core_appearance_success_saved_wearable", "Saved %1\$s '%2\$s'"),
            listOf(LocalizedStringSpec(wearableType.labelRes()), wearableName),
        )

    is AppearanceSyncSuccessReason.SavedWearableCopyBaked ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_success_saved_wearable_copy_baked", "Saved copy '%1\$s' and baked on grid"), listOf(wearableName))
}

private fun AppearanceSyncFailureReason.toSpec(): LocalizedMessageSpec = when (this) {
    AppearanceSyncFailureReason.NotConnected ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_not_connected", "Not connected to grid"))

    AppearanceSyncFailureReason.RlvaShapeRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_rlva_shape_restricted", "Shape editing is restricted by RLVa."))

    AppearanceSyncFailureReason.WornShapeMetadataUnavailable ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_worn_shape_metadata_unavailable", "Worn shape metadata could not be loaded — use Save as New instead"))

    AppearanceSyncFailureReason.WornShapeNoModify ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_worn_shape_no_modify", "Worn shape is no-modify — use Save as New instead"))

    AppearanceSyncFailureReason.ShapeUploadedBakeFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_shape_uploaded_bake_failed", "Shape uploaded, but grid rebake failed"))

    AppearanceSyncFailureReason.WearableUploadedBakeFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_wearable_uploaded_bake_failed", "Wearable uploaded, but grid rebake failed"))

    is AppearanceSyncFailureReason.GridBakeHttpError ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_grid_bake_http", "Grid bake failed (HTTP %1\$d)"), listOf(statusCode))

    is AppearanceSyncFailureReason.GridBakeRequestFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_grid_bake_request_detail", "Grid bake request failed: %1\$s"), listOf(clean))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_grid_bake_request", "Grid bake request failed"))
        }
    }

    is AppearanceSyncFailureReason.LegacyBakeFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_legacy_bake_detail", "Legacy appearance bake failed: %1\$s"), listOf(clean))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_legacy_bake", "Legacy appearance bake failed"))
        }
    }

    is AppearanceSyncFailureReason.ShapeSyncFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_shape_sync_detail", "Shape sync failed: %1\$s"), listOf(clean))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_shape_sync", "Shape sync failed"))
        }
    }

    is AppearanceSyncFailureReason.SaveShapeFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        when {
            isNewShape && clean != null ->
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_save_new_shape_detail", "Failed to save new shape: %1\$s"), listOf(clean))

            isNewShape ->
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_save_new_shape", "Failed to save new shape"))

            clean != null ->
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_save_shape_detail", "Failed to save shape: %1\$s"), listOf(clean))

            else ->
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_save_shape", "Failed to save shape"))
        }
    }

    is AppearanceSyncFailureReason.SaveWearableFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        when {
            isCopy && clean != null ->
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_save_wearable_copy_detail", "Failed to save wearable copy: %1\$s"), listOf(clean))

            isCopy ->
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_save_wearable_copy", "Failed to save wearable copy"))

            clean != null ->
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_save_wearable_detail", "Failed to save wearable: %1\$s"), listOf(clean))

            else ->
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_appearance_failed_save_wearable", "Failed to save wearable"))
        }
    }
}

private fun AppearanceSyncState.toSpec(): LocalizedMessageSpec? = when (this) {
    AppearanceSyncState.Idle -> null
    is AppearanceSyncState.Uploading -> stage.toSpec()
    is AppearanceSyncState.Baking -> stage.toSpec()
    is AppearanceSyncState.Succeeded -> outcome.toSpec()
    is AppearanceSyncState.Failed -> failureReason.toSpec()
}

fun AppearanceSyncState.formatLocalized(context: Context): String = toSpec()?.resolve(context).orEmpty()

@Composable
fun AppearanceSyncState.formatLocalized(): String = toSpec()?.resolveComposable().orEmpty()

private fun AvatarHealthOutcome.toSpec(): LocalizedMessageSpec = when (this) {
    AvatarHealthOutcome.Offline ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_avatar_health_offline", "Offline — connect to a region first."))

    AvatarHealthOutcome.OfflineLocalSkeletonReset ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_avatar_health_offline_local_reset", "Offline — local avatar skeleton reset."))

    AvatarHealthOutcome.NoAnimationSelected ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_avatar_health_no_animation_selected", "No animation selected."))

    is AvatarHealthOutcome.StoppedActiveAnimations ->
        LocalizedPluralSpec(ViewerResourceBridge.pluralResByName("core_avatar_health_stopped_active_animations", "Stopped %1\$d active animation.", "Stopped %1\$d active animations."), count)

    is AvatarHealthOutcome.StoppedAnimationsAndRevokedObjects ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("core_avatar_health_stopped_and_revoked", "%1\$s and %2\$s."),
            listOf(
                LocalizedPluralSpec(ViewerResourceBridge.pluralResByName("core_avatar_health_stopped_animations_clause", "Stopped %1\$d animation", "Stopped %1\$d animations"), stoppedAnimations),
                LocalizedPluralSpec(ViewerResourceBridge.pluralResByName("core_avatar_health_revoked_objects_clause", "revoked permissions from %1\$d object", "revoked permissions from %1\$d objects"), revokedObjects),
            ),
        )

    AvatarHealthOutcome.StoppedSingleAnimation ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_avatar_health_stopped_single_animation", "Stopped animation."))

    is AvatarHealthOutcome.StoppedSingleAnimationAndRevokedSource ->
        if (revokedSource) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_avatar_health_stopped_single_animation_revoked", "Stopped animation and revoked source object permissions."))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_avatar_health_stopped_single_animation", "Stopped animation."))
        }

    is AvatarHealthOutcome.RefreshedAttachments ->
        LocalizedPluralSpec(ViewerResourceBridge.pluralResByName("core_avatar_health_refreshed_attachments", "Refreshed %1\$d worn attachment.", "Refreshed %1\$d worn attachments."), count)

    AvatarHealthOutcome.RequestedAppearanceUpdate ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_avatar_health_requested_appearance_update", "Requested avatar appearance update."))

    AvatarHealthOutcome.FullAvatarResetComplete ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_avatar_health_full_reset_complete", "Full avatar reset complete."))

    is AvatarHealthOutcome.CharacterTestInProgress -> when (gender) {
        CharacterTestGender.MALE ->
            LocalizedStringSpec(
                ViewerResourceBridge.stringResByName(
                    "core_avatar_health_character_test_in_progress_male",
                    "Resetting to default male avatar…",
                ),
            )

        CharacterTestGender.FEMALE ->
            LocalizedStringSpec(
                ViewerResourceBridge.stringResByName(
                    "core_avatar_health_character_test_in_progress_female",
                    "Resetting to default female avatar…",
                ),
            )
    }

    is AvatarHealthOutcome.CharacterTestComplete ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName(
                "core_avatar_health_character_test_complete",
                "Character Test complete: applied %1\$s and rebaked appearance.",
            ),
            listOf(starterFolderName),
        )

    is AvatarHealthOutcome.CharacterTestCompleteWithBackup ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName(
                "core_avatar_health_character_test_complete_with_backup",
                "Character Test complete: saved backup \"%2\$s\", applied %1\$s, and rebaked appearance.",
            ),
            listOf(starterFolderName, backupOutfitName),
        )

    is AvatarHealthOutcome.CharacterTestBlockedByRlva -> {
        val detail = reason?.trim()?.takeIf { it.isNotEmpty() }
        if (detail != null) {
            LocalizedStringSpec(
                ViewerResourceBridge.stringResByName(
                    "core_avatar_health_character_test_blocked_rlva_detail",
                    "Character Test blocked by RLVa: %1\$s",
                ),
                listOf(detail),
            )
        } else {
            LocalizedStringSpec(
                ViewerResourceBridge.stringResByName(
                    "core_avatar_health_character_test_blocked_rlva",
                    "Character Test blocked by active RLVa restrictions.",
                ),
            )
        }
    }

    is AvatarHealthOutcome.CharacterTestStarterFolderMissing -> when (gender) {
        CharacterTestGender.MALE ->
            LocalizedStringSpec(
                ViewerResourceBridge.stringResByName(
                    "core_avatar_health_character_test_missing_male",
                    "Could not find a default male starter avatar in Library/Clothing/Initial Outfits.",
                ),
            )

        CharacterTestGender.FEMALE ->
            LocalizedStringSpec(
                ViewerResourceBridge.stringResByName(
                    "core_avatar_health_character_test_missing_female",
                    "Could not find a default female starter avatar in Library/Clothing/Initial Outfits.",
                ),
            )
    }

    is AvatarHealthOutcome.CharacterTestFailed -> {
        val detail = reason?.trim()?.takeIf { it.isNotEmpty() }
        if (detail != null) {
            LocalizedStringSpec(
                ViewerResourceBridge.stringResByName(
                    "core_avatar_health_character_test_failed_detail",
                    "Character Test failed: %1\$s",
                ),
                listOf(detail),
            )
        } else {
            LocalizedStringSpec(
                ViewerResourceBridge.stringResByName(
                    "core_avatar_health_character_test_failed",
                    "Character Test failed without replacing your current outfit.",
                ),
            )
        }
    }
}

fun AvatarHealthOutcome.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun AvatarHealthOutcome.formatLocalized(): String = toSpec().resolveComposable()

fun AvatarHealthActionResult.formatLocalized(context: Context): String = outcome.formatLocalized(context)

@Composable
fun AvatarHealthActionResult.formatLocalized(): String = outcome.formatLocalized()

private fun LinkValidationError.toSpec(): LocalizedStringSpec = when (this) {
    LinkValidationError.EMPTY_VALUE ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_contact_link_error_empty_value", "Enter a value"))

    LinkValidationError.INVALID_TELEGRAM_USERNAME ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_contact_link_error_invalid_telegram", "Telegram username must be 5–32 letters, numbers, or _"))

    LinkValidationError.INVALID_DISCORD_IDENTIFIER ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_contact_link_error_invalid_discord", "Enter a Discord username or invite link"))

    LinkValidationError.INVALID_WEB_ADDRESS ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_contact_link_error_invalid_web_address", "Enter a valid web address"))

    LinkValidationError.UNSUPPORTED_WEB_SCHEME ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_contact_link_error_unsupported_web_scheme", "Web links must start with http:// or https://"))

    LinkValidationError.URL_CREDENTIALS_NOT_ALLOWED ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_contact_link_error_url_credentials_not_allowed", "URLs with embedded credentials are not allowed"))
}

fun LinkValidationError.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun LinkValidationError.formatLocalized(): String = toSpec().resolveComposable()

fun LinkResult.Error.formatLocalized(context: Context): String = error.formatLocalized(context)

@Composable
fun LinkResult.Error.formatLocalized(): String = error.formatLocalized()

fun SaveOutfitResult.Failed.formatLocalized(context: Context): String = failureReason.formatLocalized(context)

@Composable
fun SaveOutfitResult.Failed.formatLocalized(): String = failureReason.formatLocalized()

fun SaveOutfitResult.Failed.toUiText(): UiText = failureReason.toSpec().toUiText()

/** Formats a typed [SaveOutfitResult] into a clear user-facing status message. */
fun formatSaveOutfitResultMessage(result: SaveOutfitResult): UiText = when (result) {
    is SaveOutfitResult.Success -> {
        val saved = UiText.PluralResource(
            ViewerResourceBridge.pluralResByName("social_inventory_saved_outfit", "Saved outfit \"%1\$s\" (%2\$d item)", "Saved outfit \"%1\$s\" (%2\$d items)"),
            result.linkedItemCount,
            result.outfitName,
            result.linkedItemCount,
        )
        val notes = buildList {
            if (result.skippedBrokenLinkCount > 0) {
                add(
                    UiText.PluralResource(
                        ViewerResourceBridge.pluralResByName("core_notice_broken_outfit_links_skipped", "Skipped %1\$d broken link in outfit.", "Skipped %1\$d broken links in outfit."),
                        result.skippedBrokenLinkCount,
                        result.skippedBrokenLinkCount,
                    ),
                )
            }
            if (result.skippedLibraryItemCount > 0) {
                add(
                    UiText.PluralResource(
                        ViewerResourceBridge.pluralResByName("core_notice_library_outfit_items_skipped", "Skipped %1\$d Library item that cannot be linked in an outfit.", "Skipped %1\$d Library items that cannot be linked in an outfit."),
                        result.skippedLibraryItemCount,
                        result.skippedLibraryItemCount,
                    ),
                )
            }
        }
        notes.fold<UiText, UiText>(saved) { acc, note ->
            UiText.StringResource(
                ViewerResourceBridge.stringResByName("social_inventory_saved_outfit_with_note", "%1\$s · %2\$s"),
                acc,
                note,
            )
        }
    }

    is SaveOutfitResult.PartialFailure -> {
        val detail = result.reason?.takeIf { it.isNotBlank() }
        if (detail != null) {
            UiText.PluralResource(
                ViewerResourceBridge.pluralResByName("social_inventory_saved_outfit_partial_detail", "Warning: saved \"%1\$s\" with %2\$d linked and %3\$d failed; active outfit unchanged (%4\$s)", "Warning: saved \"%1\$s\" with %2\$d linked and %3\$d failed; active outfit unchanged (%4\$s)"),
                result.linkedItemCount,
                result.outfitName,
                result.linkedItemCount,
                result.failedItemCount,
                detail,
            )
        } else {
            UiText.PluralResource(
                ViewerResourceBridge.pluralResByName("social_inventory_saved_outfit_partial", "Warning: saved \"%1\$s\" with %2\$d linked and %3\$d failed; active outfit unchanged", "Warning: saved \"%1\$s\" with %2\$d linked and %3\$d failed; active outfit unchanged"),
                result.linkedItemCount,
                result.outfitName,
                result.linkedItemCount,
                result.failedItemCount,
            )
        }
    }

    is SaveOutfitResult.Failed -> result.toUiText()

    SaveOutfitResult.NotConnected -> UiText.StringResource(ViewerResourceBridge.stringResByName("social_inventory_save_outfit_not_connected", "Not connected to Second Life. Connect first to save an outfit."))
}
