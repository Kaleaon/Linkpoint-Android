package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost

internal enum class OutfitsSubViewMode {
    WORN,
    SAVED,
    STARTERS,
}

internal enum class QuickStripAction {
    REMOVE_ALL_CLOTHES,
    DETACH_ALL_ATTACHMENTS,
}

internal interface OutfitsRecompositionObserver {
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
}

internal val LocalOutfitsRecompositionObserver =
    staticCompositionLocalOf<OutfitsRecompositionObserver?> { null }

/**
 * Returns `true` when RLVa is enabled and `@showinv=n` currently locks inventory and outfit views.
 */
@Composable
internal fun rememberRlvaInventoryLocked(host: ViewerHost): Boolean {
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    return remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canOpenInventory()
    }
}

/**
 * Renders [RlvaLockedScreenPlaceholder] for outfit/wardrobe surfaces blocked by `@showinv=n`,
 * keeping emergency RLVa release controls reachable.
 */
@Composable
internal fun OutfitsRlvaLockedPlaceholder(
    host: ViewerHost,
    title: String,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    RlvaLockedScreenPlaceholder(
        title = title,
        message = stringResource(R.string.world_rlva_inventory_locked_message),
        onEmergencyClear = { host.session.clearRlvaRestrictions() },
        onDisableRlva = { host.setRlvaEnabled(false) },
        modifier = modifier.testTag(testTag),
    )
}
