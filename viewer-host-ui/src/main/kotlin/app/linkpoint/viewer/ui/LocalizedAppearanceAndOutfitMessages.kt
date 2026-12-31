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
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
private fun AppearanceUploadStage.toSpec(): LocalizedMessageSpec = when (this) {
    AppearanceUploadStage.UploadingShape ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_upload_shape)

    AppearanceUploadStage.SavingNewShape ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_save_new_shape)

    is AppearanceUploadStage.UploadingWearable ->
        LocalizedStringSpec(
            UiComponentsR.string.core_appearance_upload_wearable,
            listOf(LocalizedStringSpec(wearableType.labelRes())),
        )

    is AppearanceUploadStage.SavingNewWearable ->
        LocalizedStringSpec(
            UiComponentsR.string.core_appearance_save_new_wearable,
            listOf(LocalizedStringSpec(wearableType.labelRes())),
        )
}

private fun AppearanceBakeStage.toSpec(): LocalizedMessageSpec = when (this) {
    AppearanceBakeStage.REQUESTING_GRID_BAKE ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_bake_requesting)

    AppearanceBakeStage.SYNCING_BODY_SHAPE ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_bake_syncing_shape)

    AppearanceBakeStage.BAKING_APPEARANCE ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_bake_in_progress)
}

private fun AppearanceSyncSuccessReason.toSpec(): LocalizedMessageSpec = when (this) {
    AppearanceSyncSuccessReason.SyncedToGrid ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_success_synced_to_grid)

    AppearanceSyncSuccessReason.BakedOnGrid ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_success_baked_on_grid)

    AppearanceSyncSuccessReason.SyncedBodyShape ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_success_synced_body_shape)

    AppearanceSyncSuccessReason.SavedAndSyncedShape ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_success_saved_and_synced_shape)

    is AppearanceSyncSuccessReason.SavedNewShapeBaked ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_success_saved_new_shape_baked, listOf(shapeName))

    is AppearanceSyncSuccessReason.SavedNewShapeSynced ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_success_saved_new_shape_synced, listOf(shapeName))

    is AppearanceSyncSuccessReason.SavedBodyShape ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_success_saved_body_shape, listOf(shapeName))

    is AppearanceSyncSuccessReason.SavedAndEquippedNewShape ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_success_saved_and_equipped_new_shape, listOf(shapeName))

    is AppearanceSyncSuccessReason.SavedWearable ->
        LocalizedStringSpec(
            UiComponentsR.string.core_appearance_success_saved_wearable,
            listOf(LocalizedStringSpec(wearableType.labelRes()), wearableName),
        )

    is AppearanceSyncSuccessReason.SavedWearableCopyBaked ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_success_saved_wearable_copy_baked, listOf(wearableName))
}

private fun AppearanceSyncFailureReason.toSpec(): LocalizedMessageSpec = when (this) {
    AppearanceSyncFailureReason.NotConnected ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_not_connected)

    AppearanceSyncFailureReason.RlvaShapeRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_rlva_shape_restricted)

    AppearanceSyncFailureReason.WornShapeMetadataUnavailable ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_worn_shape_metadata_unavailable)

    AppearanceSyncFailureReason.WornShapeNoModify ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_worn_shape_no_modify)

    AppearanceSyncFailureReason.ShapeUploadedBakeFailed ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_shape_uploaded_bake_failed)

    AppearanceSyncFailureReason.WearableUploadedBakeFailed ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_wearable_uploaded_bake_failed)

    is AppearanceSyncFailureReason.GridBakeHttpError ->
        LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_grid_bake_http, listOf(statusCode))

    is AppearanceSyncFailureReason.GridBakeRequestFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_grid_bake_request_detail, listOf(clean))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_grid_bake_request)
        }
    }

    is AppearanceSyncFailureReason.LegacyBakeFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_legacy_bake_detail, listOf(clean))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_legacy_bake)
        }
    }

    is AppearanceSyncFailureReason.ShapeSyncFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_shape_sync_detail, listOf(clean))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_shape_sync)
        }
    }

    is AppearanceSyncFailureReason.SaveShapeFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        when {
            isNewShape && clean != null ->
                LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_save_new_shape_detail, listOf(clean))

            isNewShape ->
                LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_save_new_shape)

            clean != null ->
                LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_save_shape_detail, listOf(clean))

            else ->
                LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_save_shape)
        }
    }

    is AppearanceSyncFailureReason.SaveWearableFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        when {
            isCopy && clean != null ->
                LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_save_wearable_copy_detail, listOf(clean))

            isCopy ->
                LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_save_wearable_copy)

            clean != null ->
                LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_save_wearable_detail, listOf(clean))

            else ->
                LocalizedStringSpec(UiComponentsR.string.core_appearance_failed_save_wearable)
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
        LocalizedStringSpec(UiComponentsR.string.core_avatar_health_offline)

    AvatarHealthOutcome.OfflineLocalSkeletonReset ->
        LocalizedStringSpec(UiComponentsR.string.core_avatar_health_offline_local_reset)

    AvatarHealthOutcome.NoAnimationSelected ->
        LocalizedStringSpec(UiComponentsR.string.core_avatar_health_no_animation_selected)

    is AvatarHealthOutcome.StoppedActiveAnimations ->
        LocalizedPluralSpec(UiComponentsR.plurals.core_avatar_health_stopped_active_animations, count)

    is AvatarHealthOutcome.StoppedAnimationsAndRevokedObjects ->
        LocalizedStringSpec(
            UiComponentsR.string.core_avatar_health_stopped_and_revoked,
            listOf(
                LocalizedPluralSpec(UiComponentsR.plurals.core_avatar_health_stopped_animations_clause, stoppedAnimations),
                LocalizedPluralSpec(UiComponentsR.plurals.core_avatar_health_revoked_objects_clause, revokedObjects),
            ),
        )

    AvatarHealthOutcome.StoppedSingleAnimation ->
        LocalizedStringSpec(UiComponentsR.string.core_avatar_health_stopped_single_animation)

    is AvatarHealthOutcome.StoppedSingleAnimationAndRevokedSource ->
        if (revokedSource) {
            LocalizedStringSpec(UiComponentsR.string.core_avatar_health_stopped_single_animation_revoked)
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_avatar_health_stopped_single_animation)
        }

    is AvatarHealthOutcome.RefreshedAttachments ->
        LocalizedPluralSpec(UiComponentsR.plurals.core_avatar_health_refreshed_attachments, count)

    AvatarHealthOutcome.RequestedAppearanceUpdate ->
        LocalizedStringSpec(UiComponentsR.string.core_avatar_health_requested_appearance_update)

    AvatarHealthOutcome.FullAvatarResetComplete ->
        LocalizedStringSpec(UiComponentsR.string.core_avatar_health_full_reset_complete)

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
        LocalizedStringSpec(UiComponentsR.string.core_contact_link_error_empty_value)

    LinkValidationError.INVALID_TELEGRAM_USERNAME ->
        LocalizedStringSpec(UiComponentsR.string.core_contact_link_error_invalid_telegram)

    LinkValidationError.INVALID_DISCORD_IDENTIFIER ->
        LocalizedStringSpec(UiComponentsR.string.core_contact_link_error_invalid_discord)

    LinkValidationError.INVALID_WEB_ADDRESS ->
        LocalizedStringSpec(UiComponentsR.string.core_contact_link_error_invalid_web_address)

    LinkValidationError.UNSUPPORTED_WEB_SCHEME ->
        LocalizedStringSpec(UiComponentsR.string.core_contact_link_error_unsupported_web_scheme)

    LinkValidationError.URL_CREDENTIALS_NOT_ALLOWED ->
        LocalizedStringSpec(UiComponentsR.string.core_contact_link_error_url_credentials_not_allowed)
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
            UiComponentsR.plurals.social_inventory_saved_outfit,
            result.linkedItemCount,
            result.outfitName,
            result.linkedItemCount,
        )
        val notes = buildList {
            if (result.skippedBrokenLinkCount > 0) {
                add(
                    UiText.PluralResource(
                        UiComponentsR.plurals.core_notice_broken_outfit_links_skipped,
                        result.skippedBrokenLinkCount,
                        result.skippedBrokenLinkCount,
                    ),
                )
            }
            if (result.skippedLibraryItemCount > 0) {
                add(
                    UiText.PluralResource(
                        UiComponentsR.plurals.core_notice_library_outfit_items_skipped,
                        result.skippedLibraryItemCount,
                        result.skippedLibraryItemCount,
                    ),
                )
            }
        }
        notes.fold<UiText, UiText>(saved) { acc, note ->
            UiText.StringResource(
                UiComponentsR.string.social_inventory_saved_outfit_with_note,
                acc,
                note,
            )
        }
    }

    is SaveOutfitResult.PartialFailure -> {
        val detail = result.reason?.takeIf { it.isNotBlank() }
        if (detail != null) {
            UiText.PluralResource(
                UiComponentsR.plurals.social_inventory_saved_outfit_partial_detail,
                result.linkedItemCount,
                result.outfitName,
                result.linkedItemCount,
                result.failedItemCount,
                detail,
            )
        } else {
            UiText.PluralResource(
                UiComponentsR.plurals.social_inventory_saved_outfit_partial,
                result.linkedItemCount,
                result.outfitName,
                result.linkedItemCount,
                result.failedItemCount,
            )
        }
    }

    is SaveOutfitResult.Failed -> result.toUiText()

    SaveOutfitResult.NotConnected -> UiText.StringResource(UiComponentsR.string.social_inventory_save_outfit_not_connected)
}
