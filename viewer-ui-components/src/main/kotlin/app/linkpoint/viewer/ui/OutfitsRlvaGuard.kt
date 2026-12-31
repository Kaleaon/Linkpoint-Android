package app.linkpoint.viewer.ui

import app.linkpoint.viewer.host.R as ViewerHostR
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.ViewerHost

enum class OutfitsSubViewMode {
    WORN,
    SAVED,
    STARTERS,
}

enum class QuickStripAction {
    REMOVE_ALL_CLOTHES,
    DETACH_ALL_ATTACHMENTS,
}

interface OutfitsRecompositionObserver {
    fun onOutfitsTabComposed() {}
    fun onHeroHeaderComposed() {}
    fun onWornSubViewComposed() {}
    fun onSavedSubViewComposed() {}
    fun onAvatarHealthSheetComposed() {}
    fun onBomLayerManagerTabComposed() {}
    fun onBomWearablesStatusCardComposed() {}
    fun onTryOnSandboxBannerHostComposed() {}
    fun onTryOnDiffRefreshed() {}
    fun onWorldWornHudSheetComposed() {}
    fun onOutfitLookbookSheetComposed() {}
    fun onLookbookThumbnailBoxComposed() {}
    fun onWardrobeHygieneScanExecuted(totalIssueCount: Int) {}
}

val LocalOutfitsRecompositionObserver =
    staticCompositionLocalOf<OutfitsRecompositionObserver?> { null }

/**
 * Renders [RlvaLockedScreenPlaceholder] for outfit/wardrobe surfaces blocked by `@showinv=n`,
 * keeping emergency RLVa release controls reachable.
 */
@Composable
fun OutfitsRlvaLockedPlaceholder(
    host: ViewerHost,
    title: String,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    RlvaLockedScreenPlaceholder(
        title = title,
        message = stringResource(ViewerHostR.string.world_rlva_inventory_locked_message),
        onEmergencyClear = { host.session.clearRlvaRestrictions() },
        onDisableRlva = { host.setRlvaEnabled(false) },
        modifier = modifier.testTag(testTag),
    )
}
