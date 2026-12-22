package app.linkpoint.viewer.ui

import app.linkpoint.core.model.SaveOutfitResult
import app.linkpoint.viewer.R

/** Formats a typed [SaveOutfitResult] into a clear user-facing status message. */
internal fun formatSaveOutfitResultMessage(result: SaveOutfitResult): UiText = when (result) {
    is SaveOutfitResult.Success -> {
        val saved = UiText.PluralResource(
            R.plurals.social_inventory_saved_outfit,
            result.linkedItemCount,
            result.outfitName,
            result.linkedItemCount,
        )
        val notes = buildList {
            if (result.skippedBrokenLinkCount > 0) {
                add(
                    UiText.PluralResource(
                        R.plurals.core_notice_broken_outfit_links_skipped,
                        result.skippedBrokenLinkCount,
                        result.skippedBrokenLinkCount,
                    ),
                )
            }
            if (result.skippedLibraryItemCount > 0) {
                add(
                    UiText.PluralResource(
                        R.plurals.core_notice_library_outfit_items_skipped,
                        result.skippedLibraryItemCount,
                        result.skippedLibraryItemCount,
                    ),
                )
            }
        }
        notes.fold<UiText, UiText>(saved) { acc, note ->
            UiText.StringResource(
                R.string.social_inventory_saved_outfit_with_note,
                acc,
                note,
            )
        }
    }

    is SaveOutfitResult.PartialFailure -> {
        val detail = result.reason?.takeIf { it.isNotBlank() }
        if (detail != null) {
            UiText.PluralResource(
                R.plurals.social_inventory_saved_outfit_partial_detail,
                result.linkedItemCount,
                result.outfitName,
                result.linkedItemCount,
                result.failedItemCount,
                detail,
            )
        } else {
            UiText.PluralResource(
                R.plurals.social_inventory_saved_outfit_partial,
                result.linkedItemCount,
                result.outfitName,
                result.linkedItemCount,
                result.failedItemCount,
            )
        }
    }

    is SaveOutfitResult.Failed -> result.toUiText()

    SaveOutfitResult.NotConnected -> UiText.StringResource(R.string.social_inventory_save_outfit_not_connected)
}
