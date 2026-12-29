package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

/**
 * Returns `true` when RLVa is enabled and `@showinv=n` currently locks inventory-backed views.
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
 * Returns `true` when RLVa is enabled and `@viewtexture=n` currently blocks texture previews.
 */
@Composable
internal fun rememberRlvaTextureViewLocked(host: ViewerHost): Boolean {
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    return remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canViewTexture()
    }
}

/**
 * Returns `true` when the resident can change their active group tag or role title, or `false`
 * when RLVa is enabled and `@setgroup=n` is currently active.
 */
@Composable
internal fun rememberRlvaCanSetGroup(host: ViewerHost): Boolean {
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    return remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canSetGroup()
    }
}

/**
 * Renders [RlvaLockedModalPlaceholder] inside a dismissible [ThemedDialog] for modal editors and
 * loaders blocked by `@showinv=n`, keeping emergency release controls reachable.
 */
@Composable
internal fun RlvaInventoryLockedModalDialog(
    host: ViewerHost,
    title: String,
    testTag: String,
    onDismiss: () -> Unit,
) {
    RlvaLockedModalDialog(
        host = host,
        title = title,
        message = stringResource(R.string.world_rlva_inventory_locked_message),
        testTag = testTag,
        onDismiss = onDismiss,
    )
}

/**
 * Renders [RlvaLockedModalPlaceholder] inside a dismissible [ThemedDialog] for texture preview
 * modals blocked by `@viewtexture=n`, keeping emergency release controls reachable.
 */
@Composable
internal fun RlvaTextureViewLockedModalDialog(
    host: ViewerHost,
    title: String,
    testTag: String,
    onDismiss: () -> Unit,
) {
    RlvaLockedModalDialog(
        host = host,
        title = title,
        message = stringResource(R.string.world_rlva_texture_view_locked_message),
        testTag = testTag,
        onDismiss = onDismiss,
    )
}

@Composable
internal fun RlvaLockedModalDialog(
    host: ViewerHost,
    title: String,
    message: String,
    testTag: String,
    onDismiss: () -> Unit,
) {
    ThemedDialog(
        title = title,
        onDismissRequest = onDismiss,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(R.string.social_info_close))
            }
        },
    ) {
        RlvaLockedModalPlaceholder(
            title = title,
            message = message,
            onEmergencyClear = { host.session.clearRlvaRestrictions() },
            onDisableRlva = { host.setRlvaEnabled(false) },
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
internal fun rememberProjectedGestureItems(
    items: Map<UUID, List<InventoryItem>>,
    assetType: Int,
    isCrawling: Boolean,
    activeLocaleTags: String,
    activeLocale: Locale,
    filterDispatcher: CoroutineDispatcher,
): List<InventoryItem> {
    var projected by remember { mutableStateOf<List<InventoryItem>>(emptyList()) }
    var hasLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(items, assetType, activeLocaleTags, activeLocale) {
        val debounceMs = InventoryActionLogic.queryCoalescingDelayMs(
            queryChanged = false,
            isCrawling = isCrawling,
            hasPreviousResult = hasLoaded,
        )
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        val next = InventoryActionLogic.projectItemsByAssetTypeOffMainThread(
            items = items,
            assetType = assetType,
            dispatcher = filterDispatcher,
            locale = activeLocale,
        )
        withContext(Dispatchers.Main.immediate) {
            projected = next
            hasLoaded = true
        }
    }
    return projected
}
