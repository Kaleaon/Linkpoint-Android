package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.attachmentOccupancySnapshot
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.previewAttachConflict
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge

/**
 * Formats an attach or wear [OutfitActionResult] through [InventoryActionLogic.formatOutfitActionResult],
 * using [ViewerResourceBridge.stringResByName("outfits_item_added", "Added %1\$s")] when [add] is true and [ViewerResourceBridge.stringResByName("outfits_item_wearing", "Wearing %1\$s")] when
 * [add] is false (replace).
 */
fun formatAttachOrWearResult(
    context: Context,
    result: OutfitActionResult,
    itemName: String,
    add: Boolean,
    preferResultDetail: Boolean = false,
): OutfitStatusMessage {
    val fallbackSuccess = context.getString(
        if (add) ViewerResourceBridge.stringResByName("outfits_item_added", "Added %1\$s") else ViewerResourceBridge.stringResByName("outfits_item_wearing", "Wearing %1\$s"),
        itemName,
    )
    return OutfitStatusMessage(
        text = InventoryActionLogic.formatOutfitActionResult(context, result) { ok ->
            if (preferResultDetail) ok.formatLocalizedDetail(context, fallbackSuccess) else fallbackSuccess
        },
        isError = !result.isSuccess,
    )
}

/**
 * Shared coordinator that owns attachment conflict resolution and attachment-point picker state
 * across outfit and wearable entry points (`FavoriteWearablesTab`, `OutfitsSavedSubView`,
 * `OutfitLookbookSheet`, and future adopters such as `OutfitsWornSubView` and `BomLayerManagerTab`).
 *
 * Resolves inventory links via [InventoryState.resolveItem], checks [InventoryState.isAttachableAssetType],
 * runs preflight `previewAttachConflict` before mutating attachable items, recovers from
 * [OutfitActionResult.AttachmentLimitReached] by re-checking `previewAttachConflict`, and routes
 * every [OutfitActionResult] through [formatStatus].
 */
@Stable
class AttachmentConflictCoordinator(
    private val inventoryProvider: () -> InventoryState,
    private val previewConflict: (item: InventoryItem, attachmentPt: Int, add: Boolean) -> AttachConflictPreview,
    private val attachItemExecutor: (item: InventoryItem, attachmentPt: Int, add: Boolean) -> OutfitActionResult,
    private val wearItemExecutor: (item: InventoryItem, replace: Boolean) -> OutfitActionResult,
    private val formatStatus: (result: OutfitActionResult, itemName: String, add: Boolean, isLibraryItem: Boolean) -> OutfitStatusMessage,
    private val onStatus: (OutfitStatusMessage) -> Unit,
    private val onAttachResult: (InventoryItem, OutfitActionResult) -> Unit = { _, _ -> },
) {
    var pendingAttachConflict by mutableStateOf<AttachConflictPreview?>(null)
        private set

    var attachPickerItem by mutableStateOf<InventoryItem?>(null)
        private set

    var attachPickerInitialFilter by mutableStateOf(AttachmentPointFilter.ALL)
        private set

    /**
     * Attaches [item] (in Add or Replace mode) with preflight conflict checking and post-cap recovery.
     */
    fun attachItem(
        item: InventoryItem,
        add: Boolean,
        attachmentPt: Int = 0,
        displayName: String? = null,
        onConflictOpened: () -> Unit = {},
    ) {
        val inv = inventoryProvider()
        val resolvedItem = inv.resolveItem(item)
        val isLibraryItem = inv.isLibraryItem(resolvedItem)
        val itemName = displayName?.takeIf { it.isNotBlank() } ?: resolvedItem.name.ifBlank { item.name }
        val isAttachable = InventoryState.isAttachableAssetType(resolvedItem.assetType)
        if (isAttachable) {
            val preview = previewConflict(item, attachmentPt, add)
            if (preview.requiresResolution) {
                pendingAttachConflict = preview
                onConflictOpened()
                return
            }
        }
        val result = attachItemExecutor(item, attachmentPt, add)
        if (isAttachable && result is OutfitActionResult.AttachmentLimitReached) {
            val refreshedPreview = previewConflict(item, attachmentPt, add)
            if (refreshedPreview.requiresResolution) {
                pendingAttachConflict = refreshedPreview
                onConflictOpened()
                return
            }
        }
        onStatus(formatStatus(result, itemName, add, isLibraryItem))
        onAttachResult(item, result)
    }

    /**
     * Wears or attaches [item] (with [replace] mapped to `add = !replace`).
     *
     * Attachable items (objects and meshes) run preflight `previewAttachConflict` and cap-error
     * recovery; non-attachable wearable layers proceed directly to [wearItemExecutor] without
     * opening the attachment conflict sheet.
     */
    fun wearOrAttachItem(
        item: InventoryItem,
        replace: Boolean,
        displayName: String? = null,
        onConflictOpened: () -> Unit = {},
    ) {
        val inv = inventoryProvider()
        val resolvedItem = inv.resolveItem(item)
        val isLibraryItem = inv.isLibraryItem(resolvedItem)
        val itemName = displayName?.takeIf { it.isNotBlank() } ?: resolvedItem.name.ifBlank { item.name }
        val add = !replace
        val isAttachable = InventoryState.isAttachableAssetType(resolvedItem.assetType)
        if (isAttachable) {
            val preview = previewConflict(item, 0, add)
            if (preview.requiresResolution) {
                pendingAttachConflict = preview
                onConflictOpened()
                return
            }
        }
        val result = wearItemExecutor(item, replace)
        if (isAttachable && result is OutfitActionResult.AttachmentLimitReached) {
            val refreshedPreview = previewConflict(item, 0, add)
            if (refreshedPreview.requiresResolution) {
                pendingAttachConflict = refreshedPreview
                onConflictOpened()
                return
            }
        }
        onStatus(formatStatus(result, itemName, add, isLibraryItem))
    }

    fun showAttachPicker(
        item: InventoryItem,
        initialFilter: AttachmentPointFilter = AttachmentPointFilter.ALL,
    ) {
        attachPickerInitialFilter = initialFilter
        attachPickerItem = item
    }

    fun showAttachPickerForFreeSlot(item: InventoryItem) {
        showAttachPicker(item, AttachmentPointFilter.FREE_ONLY)
    }

    fun dismissAttachPicker() {
        attachPickerItem = null
    }

    fun updatePendingAttachConflict(preview: AttachConflictPreview?) {
        pendingAttachConflict = preview
    }

    fun dismissPendingAttachConflict() {
        pendingAttachConflict = null
    }
}

/**
 * Remembers an [AttachmentConflictCoordinator] wired to [host]'s [app.linkpoint.core.ViewerSession]
 * and localized [InventoryActionLogic.formatOutfitActionResult] formatting.
 */
@Composable
fun rememberAttachmentConflictCoordinator(
    host: ViewerHost,
    onStatus: (OutfitStatusMessage) -> Unit,
    onAttachResult: (InventoryItem, OutfitActionResult) -> Unit = { _, _ -> },
): AttachmentConflictCoordinator {
    val ctx = LocalContext.current
    val currentOnStatus by rememberUpdatedState(onStatus)
    val currentOnAttachResult by rememberUpdatedState(onAttachResult)
    return remember(host, ctx) {
        AttachmentConflictCoordinator(
            inventoryProvider = { host.session.inventory.value },
            previewConflict = { item, attachmentPt, add ->
                host.session.previewAttachConflict(
                    item = item,
                    attachmentPt = attachmentPt,
                    add = add,
                )
            },
            attachItemExecutor = { item, attachmentPt, add ->
                host.session.attachInventoryItemResult(
                    item = item,
                    attachmentPt = attachmentPt,
                    add = add,
                )
            },
            wearItemExecutor = { item, replace ->
                host.session.wearItemResult(item, replace = replace)
            },
            formatStatus = { result, itemName, add, isLibraryItem ->
                formatAttachOrWearResult(
                    context = ctx,
                    result = result,
                    itemName = itemName,
                    add = add,
                    preferResultDetail = isLibraryItem,
                )
            },
            onStatus = { status -> currentOnStatus(status) },
            onAttachResult = { item, result -> currentOnAttachResult(item, result) },
        )
    }
}

/**
 * Shared Compose host that mounts [OutfitsWornAttachPickerAndConflictHost] for [coordinator].
 *
 * Short-circuits before collecting session/RLVa flows when no picker or conflict sheet is open
 * so outfit lists do not incur extra recompositions during normal browsing.
 */
@Composable
fun AttachmentConflictCoordinatorHost(
    host: ViewerHost,
    coordinator: AttachmentConflictCoordinator,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    onStatus: (OutfitStatusMessage) -> Unit,
    onAttachResult: (InventoryItem, OutfitActionResult) -> Unit = { _, _ -> },
) {
    val attachPickerItem = coordinator.attachPickerItem
    val pendingAttachConflict = coordinator.pendingAttachConflict
    if (attachPickerItem == null && pendingAttachConflict == null) return

    val ctx = LocalContext.current
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val selfAttachmentRevision by host.session.scene.selfAttachmentRevision.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val selfId = host.session.selfId
    val occupancySnapshot = remember(
        inv,
        wornAttachmentIds,
        selfAttachmentRevision,
        selfId,
    ) {
        host.session.attachmentOccupancySnapshot()
    }

    AttachmentConflictHostBridge.renderer.OutfitsWornAttachPickerAndConflictHost(
        host = host,
        ctx = ctx,
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitMutationBusy,
        rlvaEnabled = rlvaEnabled,
        rlvaRestrictions = rlvaRestrictions,
        wornAttachmentIds = wornAttachmentIds,
        selfAttachmentRevision = selfAttachmentRevision,
        activeLocaleTags = activeLocaleTags,
        occupancySnapshot = occupancySnapshot,
        attachPickerItem = attachPickerItem,
        attachPickerInitialFilter = coordinator.attachPickerInitialFilter,
        pendingAttachConflict = pendingAttachConflict,
        onDismissAttachPicker = coordinator::dismissAttachPicker,
        onShowAttachPickerForFreeSlot = coordinator::showAttachPickerForFreeSlot,
        onSetPendingAttachConflict = coordinator::updatePendingAttachConflict,
        onStatus = onStatus,
        onAttachResult = onAttachResult,
    )
}

enum class AttachmentPointFilter {
    ALL,
    FREE_ONLY,
    OCCUPIED,
    HUD,
}

interface AttachmentConflictHostRenderer {
    @Composable
    fun OutfitsWornAttachPickerAndConflictHost(
        host: ViewerHost,
        ctx: Context,
        isConnected: Boolean,
        isOutfitMutationBusy: Boolean,
        rlvaEnabled: Boolean,
        rlvaRestrictions: Any?,
        wornAttachmentIds: Set<java.util.UUID>,
        selfAttachmentRevision: Long,
        activeLocaleTags: String,
        occupancySnapshot: app.linkpoint.core.model.AttachmentOccupancySnapshot,
        attachPickerItem: InventoryItem?,
        attachPickerInitialFilter: AttachmentPointFilter,
        pendingAttachConflict: AttachConflictPreview?,
        onDismissAttachPicker: () -> Unit,
        onShowAttachPickerForFreeSlot: (InventoryItem) -> Unit,
        onSetPendingAttachConflict: (AttachConflictPreview?) -> Unit,
        onStatus: (OutfitStatusMessage) -> Unit,
        onAttachResult: (InventoryItem, OutfitActionResult) -> Unit,
    )
}

object AttachmentConflictHostBridge {
    @Volatile
    var renderer: AttachmentConflictHostRenderer = NoOpAttachmentConflictHostRenderer

    fun install(renderer: AttachmentConflictHostRenderer) {
        this.renderer = renderer
    }
}

private object NoOpAttachmentConflictHostRenderer : AttachmentConflictHostRenderer {
    @Composable
    override fun OutfitsWornAttachPickerAndConflictHost(
        host: ViewerHost,
        ctx: Context,
        isConnected: Boolean,
        isOutfitMutationBusy: Boolean,
        rlvaEnabled: Boolean,
        rlvaRestrictions: Any?,
        wornAttachmentIds: Set<java.util.UUID>,
        selfAttachmentRevision: Long,
        activeLocaleTags: String,
        occupancySnapshot: app.linkpoint.core.model.AttachmentOccupancySnapshot,
        attachPickerItem: InventoryItem?,
        attachPickerInitialFilter: AttachmentPointFilter,
        pendingAttachConflict: AttachConflictPreview?,
        onDismissAttachPicker: () -> Unit,
        onShowAttachPickerForFreeSlot: (InventoryItem) -> Unit,
        onSetPendingAttachConflict: (AttachConflictPreview?) -> Unit,
        onStatus: (OutfitStatusMessage) -> Unit,
        onAttachResult: (InventoryItem, OutfitActionResult) -> Unit,
    ) = Unit
}
