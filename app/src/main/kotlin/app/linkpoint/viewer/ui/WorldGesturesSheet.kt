package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import java.util.Locale
import java.util.UUID

/**
 * In-world Gestures quick-play sheet for the 3D view, opened from the World Tools
 * sheet's Avatar & Appearance category (`world_gestures_chip` in WorldScreen).
 *
 * This is the quick-play surface only: active gestures play in one tap and inventory
 * gesture assets can be played or activated/deactivated without leaving the world.
 * The canonical Gestures Manager under More ([GesturesScreen]) remains the place for
 * search, filtering, bulk selection, and editing; the sheet links to it via
 * [onOpenManager] instead of duplicating those controls here, so the World Tools
 * sheet keeps a single Gestures entry (declutter, #2444).
 *
 * Theme-matched to every style: the sheet is a [ThemedToolPanel] and its rows draw
 * only from [MaterialTheme] / the active palette, so it restyles with every NavChrome
 * layout style and colour palette — no hardcoded colours or English here; every label
 * resolves through the same localized `world_gestures_*` strings as the manager.
 */
@Composable
fun WorldGesturesSheet(
    host: ViewerHost,
    onOpenManager: () -> Unit,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
    embeddedInSheet: Boolean = false,
) {
    val activeGestures by host.session.activeGestures.collectAsStateWithLifecycle()
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val gesturesEnabled by host.gesturesEnabled.collectAsStateWithLifecycle()
    var actionError by remember { mutableStateOf<String?>(null) }

    // Fetch the Gestures system folder (typeDefault == 21) automatically when opened.
    LaunchedEffect(inv.folders.size) {
        val gestureFolder = inv.personalSystemFolderId(21)
        if (gestureFolder != null && gestureFolder !in inv.loaded) {
            try {
                host.session.fetchInventoryFolder(gestureFolder)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort folder load; existing gestures remain usable.
            }
        }
    }

    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    var inventoryGestures by remember { mutableStateOf<List<InventoryItem>>(emptyList()) }
    LaunchedEffect(inv.items, activeLocaleTags, defaultLocale) {
        inventoryGestures = InventoryActionLogic.projectItemsByAssetTypeOffMainThread(
            items = inv.items,
            assetType = InventoryActionLogic.ASSET_GESTURE,
            dispatcher = Dispatchers.Default,
            locale = defaultLocale,
        )
    }

    WorldGesturesSheetContent(
        activeGestures = activeGestures,
        inventoryGestures = inventoryGestures,
        gesturesEnabled = gesturesEnabled,
        actionError = actionError,
        onDismissActionError = { actionError = null },
        onPlayActive = { gesture ->
            runCatching { host.session.playGesture(gesture) }
                .onFailure { actionError = it.message }
        },
        onPlayInventory = { item ->
            runCatching { host.session.playGestureItem(item) }
                .onFailure { actionError = it.message }
        },
        onActivate = { item ->
            runCatching { host.session.activateGesture(item) }
                .onFailure { actionError = it.message }
        },
        onDeactivate = { itemId ->
            runCatching { host.session.deactivateGesture(itemId) }
                .onFailure { actionError = it.message }
        },
        onOpenManager = onOpenManager,
        onClose = onClose,
        embeddedInSheet = embeddedInSheet,
        modifier = modifier,
    )
}

@Composable
internal fun WorldGesturesSheetContent(
    activeGestures: List<ActiveGesture>,
    inventoryGestures: List<InventoryItem>,
    modifier: Modifier = Modifier,
    gesturesEnabled: Boolean = true,
    actionError: String? = null,
    onDismissActionError: () -> Unit = {},
    onPlayActive: (ActiveGesture) -> Unit = {},
    onPlayInventory: (InventoryItem) -> Unit = {},
    onActivate: (InventoryItem) -> Unit = {},
    onDeactivate: (UUID) -> Unit = {},
    onOpenManager: () -> Unit = {},
    onClose: (() -> Unit)? = null,
    embeddedInSheet: Boolean = false,
) {
    val activeIds = remember(activeGestures) { activeGestures.map { it.itemId }.toSet() }

    ThemedToolPanel(
        title = stringResource(R.string.world_gestures_title),
        subtitle = pluralStringResource(
            R.plurals.world_gestures_subtitle,
            activeGestures.size,
            activeGestures.size,
        ),
        accentColor = MaterialTheme.colorScheme.secondary,
        onClose = onClose,
        closeTestTag = "world_gestures_close",
        embeddedInSheet = embeddedInSheet,
        modifier = modifier.testTag("world_gestures_sheet"),
    ) {
        actionError?.let { err ->
            LinkpointInlineStatusBanner(
                feedback = AsyncActionFeedback.Error(err),
                onDismiss = onDismissActionError,
                testTag = "world_gestures_action_error_banner",
            )
        }
        if (!gesturesEnabled) {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = MaterialTheme.shapes.small,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("world_gestures_disabled_banner"),
            ) {
                Text(
                    text = stringResource(R.string.world_gestures_disabled_banner),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                )
            }
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            item(key = "sec_active") {
                ThemedSectionTitle(
                    stringResource(R.string.world_gestures_active_section, activeGestures.size),
                )
            }
            if (activeGestures.isEmpty()) {
                item(key = "empty_active") {
                    Text(
                        text = stringResource(
                            R.string.world_gestures_no_active_gestures_yet_activate,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(activeGestures, key = { "world_active_${it.itemId}" }) { gesture ->
                    WorldActiveGestureRow(
                        gesture = gesture,
                        playEnabled = gesturesEnabled,
                        onPlay = { onPlayActive(gesture) },
                        onDeactivate = { onDeactivate(gesture.itemId) },
                    )
                }
            }

            item(key = "sec_inv") {
                Spacer(Modifier.height(4.dp))
                ThemedSectionTitle(
                    stringResource(R.string.world_gestures_inventory_section, inventoryGestures.size),
                )
            }
            if (inventoryGestures.isEmpty()) {
                item(key = "empty_inv") {
                    Text(
                        text = stringResource(R.string.world_gestures_open_your_gestures_folder_in),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(inventoryGestures, key = { "world_inv_${it.id}" }) { item ->
                    WorldInventoryGestureRow(
                        item = item,
                        isActive = item.id in activeIds,
                        playEnabled = gesturesEnabled,
                        onPlay = { onPlayInventory(item) },
                        onToggleActive = {
                            if (item.id in activeIds) onDeactivate(item.id) else onActivate(item)
                        },
                    )
                }
            }
        }
        ThemedButton(
            onClick = onOpenManager,
            variant = ThemedButtonVariant.TONAL,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("world_gestures_open_manager"),
        ) {
            Text(stringResource(R.string.world_gestures_open_manager))
        }
    }
}

@Composable
private fun WorldActiveGestureRow(
    gesture: ActiveGesture,
    playEnabled: Boolean,
    onPlay: () -> Unit,
    onDeactivate: () -> Unit,
) {
    val fallbackGestureName = stringResource(
        R.string.world_gestures_fallback_name,
        gesture.itemId.toString().take(8),
    )
    val gestureName = gesture.name.ifBlank { gesture.trigger.ifBlank { fallbackGestureName } }
    val triggerLabel = if (gesture.trigger.isNotBlank()) {
        stringResource(R.string.world_gestures_trigger_prefix, gesture.trigger)
    } else {
        ""
    }
    val stepsOrLoadingLabel = if (gesture.loaded) {
        pluralStringResource(R.plurals.world_gestures_steps_count, gesture.steps.size, gesture.steps.size)
    } else {
        stringResource(R.string.world_gestures_loading_asset)
    }
    val triggerInfo = buildString {
        if (triggerLabel.isNotBlank()) append(triggerLabel)
        if (gesture.replaceWith.isNotBlank()) {
            if (isNotEmpty()) append(" ${LocaleFormatters.directionalArrow()} ")
            append(gesture.replaceWith)
        }
        if (isNotEmpty()) append(" · ")
        append(stepsOrLoadingLabel)
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = MaterialTheme.shapes.small,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = gestureName,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = triggerInfo.ifBlank { "—" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedFilledTonalIconButton(
                onClick = onPlay,
                enabled = playEnabled,
                modifier = Modifier
                    .testTag("world_gesture_play_${gesture.itemId}")
                    .minimumInteractiveComponentSize(),
            ) {
                Icon(
                    LinkpointIcons.Media.Play,
                    contentDescription = stringResource(R.string.world_gestures_play_cd, gestureName),
                )
            }
            ThemedIconButton(
                onClick = onDeactivate,
                modifier = Modifier
                    .testTag("world_gesture_deactivate_${gesture.itemId}")
                    .minimumInteractiveComponentSize(),
            ) {
                Icon(
                    LinkpointIcons.Action.Close,
                    contentDescription = stringResource(
                        R.string.world_gestures_deactivate_cd,
                        gestureName,
                    ),
                )
            }
        }
    }
}

@Composable
private fun WorldInventoryGestureRow(
    item: InventoryItem,
    isActive: Boolean,
    playEnabled: Boolean,
    onPlay: () -> Unit,
    onToggleActive: () -> Unit,
) {
    val fallbackItemName = stringResource(
        R.string.world_gestures_fallback_name,
        item.id.toString().take(8),
    )
    val itemName = item.name.ifBlank { fallbackItemName }
    val activeLabel = stringResource(R.string.outfits_active_badge)
    val inactiveLabel = stringResource(R.string.world_gestures_inactive_gesture)

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = MaterialTheme.shapes.small,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    itemName,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (isActive) activeLabel else item.description.ifBlank { inactiveLabel },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isActive) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedIconButton(
                onClick = onPlay,
                enabled = playEnabled,
                modifier = Modifier
                    .testTag("world_gesture_item_play_${item.id}")
                    .minimumInteractiveComponentSize(),
            ) {
                Icon(
                    LinkpointIcons.Media.Play,
                    contentDescription = stringResource(R.string.world_gestures_play_cd, itemName),
                )
            }
            ThemedIconButton(
                onClick = onToggleActive,
                modifier = Modifier
                    .testTag("world_gesture_item_toggle_${item.id}")
                    .minimumInteractiveComponentSize(),
            ) {
                Icon(
                    LinkpointIcons.System.PowerDisconnect,
                    contentDescription = stringResource(
                        if (isActive) {
                            R.string.world_gestures_deactivate_cd
                        } else {
                            R.string.world_gestures_activate_cd
                        },
                        itemName,
                    ),
                    tint = if (isActive) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}
