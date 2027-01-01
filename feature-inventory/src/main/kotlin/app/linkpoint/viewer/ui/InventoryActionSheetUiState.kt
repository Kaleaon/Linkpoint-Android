package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.inventory.MarketplaceMerchantStatus
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.FavoriteWearablesSnapshot
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import java.util.UUID

@Stable
internal class InventoryActionSheetUiState(
    val sheetCtx: Context,
    val isConnected: Boolean,
    val mutationGate: InventoryMutationGateState,
    val isOpenSimGrid: Boolean,
    val suitcaseFolderId: UUID?,
    val marketplaceListingsFolderId: UUID?,
    val isMarketplaceMerchantEligible: Boolean,
    val wornWearables: Map<WearableType, List<WornWearable>>,
    val wornAttachmentIds: Set<UUID>,
    val activeGestures: List<ActiveGesture>,
    val favoriteLandmarks: List<InventoryItem>,
    val favoriteWearablesSnapshot: FavoriteWearablesSnapshot,
    val parcel: ParcelInfo?,
    val rlvaEnabled: Boolean,
    val unpackProgress: UnpackProgressState,
    val unpackRunning: Boolean,
    val isOutfitSwapBusy: Boolean,
    val canMutateOutfit: Boolean,
    val rlvaRestrictions: List<RlvaRestriction>,
    val hasUpdateMaterialCap: Boolean,
    val inventoryLocked: Boolean,
    val envLockedByRlva: Boolean,
    val rlvaAllowsRez: Boolean,
    val rlvaAllowsShare: Boolean,
    val rlvaAllowsViewTexture: Boolean,
    val rlvaAllowsViewNote: Boolean,
    val rlvaAllowsViewScript: Boolean,
    val activeWornItemIds: Set<UUID>,
    val itemActionController: InventoryItemActionController,
    val itemEligibility: InventoryItemActionEligibility?,
    val caps: InventoryActionCapabilities,
    val wornHeaderEntry: WornWearable?,
    val isAttachedItem: Boolean,
    val isActiveGesture: Boolean,
    val headerIcon: ImageVector,
    private val pendingDropHudConfirmState: MutableState<Boolean>,
    private val onOutfitNotice: (String) -> Unit,
    private val onOutfitError: (String) -> Unit,
) {
    var pendingDropHudConfirm by pendingDropHudConfirmState

    fun routeOutfitOutcome(
        result: OutfitActionResult,
        fallbackErrorMessage: String? = null,
        successMessage: (OutfitActionResult.Success) -> String,
    ) {
        InventoryActionLogic.dispatchOutfitActionOutcome(
            InventoryActionLogic.formatOutfitActionOutcome(sheetCtx, result, fallbackErrorMessage, successMessage),
            onOutfitNotice,
            onOutfitError,
        )
    }
}

@Composable
internal fun rememberInventoryActionSheetUiState(
    target: InventoryTarget,
    inv: InventoryState,
    host: ViewerHost,
    mutationBusy: Boolean,
    onOutfitNotice: (String) -> Unit,
    onOutfitError: (String) -> Unit,
): InventoryActionSheetUiState {
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val mutationGate = remember(isConnected, mutationBusy) {
        InventoryMutationGateState(
            isConnected = isConnected,
            isBusy = mutationBusy,
        )
    }
    val gridCapabilityProfile by host.session.gridCapabilityProfile.collectAsStateWithLifecycle()
    val isOpenSimGrid = gridCapabilityProfile.platform == GridPlatform.OPENSIM ||
        gridCapabilityProfile.platform == GridPlatform.LOCAL
    val suitcaseFolderId = remember(inv, isOpenSimGrid) {
        if (isOpenSimGrid) inv.suitcaseFolderId() else null
    }
    val marketplaceListingsState by host.session.marketplaceListings.collectAsStateWithLifecycle()
    val marketplaceListingsFolderId = remember(inv, isOpenSimGrid) {
        if (!isOpenSimGrid) inv.marketplaceListingsFolderId() else null
    }
    val isMarketplaceMerchantEligible = !isOpenSimGrid &&
        marketplaceListingsFolderId != null &&
        marketplaceListingsState.merchantStatus != MarketplaceMerchantStatus.NOT_MERCHANT
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val activeGestures by host.session.activeGestures.collectAsStateWithLifecycle()
    val favoriteLandmarks by host.session.favoriteLandmarks.collectAsStateWithLifecycle()
    val favoriteWearablesSnapshot by host.session.favoriteWearablesSnapshot.collectAsStateWithLifecycle()
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val unpackProgress by host.unpackProgress.collectAsStateWithLifecycle()
    val unpackRunning = unpackProgress is UnpackProgressState.Working
    val activeOutfitOperationFolderId by host.session.activeOutfitOperationFolderId.collectAsStateWithLifecycle()
    val isSessionOutfitMutationBusy by host.session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    val isOutfitSwapBusy = InventoryActionLogic.isOutfitMutationBusy(isSessionOutfitMutationBusy, activeOutfitOperationFolderId)
    val canMutateOutfit = InventoryActionLogic.canMutateOutfit(isConnected, isOutfitSwapBusy)
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val sessionCapabilities by host.session.capabilities.collectAsStateWithLifecycle()
    val hasUpdateMaterialCap = remember(sessionCapabilities) {
        InventoryActionLogic.hasUpdateMaterialCapability(sessionCapabilities)
    }
    val inventoryLocked = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canOpenInventory()
    }
    val envLockedByRlva = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canSetEnvironment()
    }
    val rlvaAllowsRez = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canRez()
    }
    val rlvaAllowsShare = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canShareWithAnyResident()
    }
    val rlvaAllowsViewTexture = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canViewTexture()
    }
    val rlvaAllowsViewNote = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canViewNote()
    }
    val rlvaAllowsViewScript = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canViewScript()
    }
    val activeWornItemIds = remember(inv, wornWearables, wornAttachmentIds) {
        inv.activeWornItemIds(
            wornWearables = wornWearables,
            wornAttachmentIds = wornAttachmentIds,
        )
    }
    val itemActionController = rememberInventoryItemActionController(host)
    val itemEligibility = remember(
        inv,
        target,
        isConnected,
        mutationBusy,
        isOutfitSwapBusy,
        inventoryLocked,
        rlvaAllowsRez,
        rlvaAllowsShare,
        rlvaAllowsViewNote,
        rlvaAllowsViewScript,
        activeWornItemIds,
        isOpenSimGrid,
        host.session.allowNoCopyRezRestoreToWorld,
    ) {
        (target as? InventoryTarget.Item)?.let { itemTarget ->
            InventoryItemActionController.evaluate(
                state = inv,
                item = itemTarget.item,
                isConnected = isConnected,
                isBusy = mutationBusy,
                isOutfitMutationBusy = isOutfitSwapBusy,
                isInventoryLockedByRlva = inventoryLocked,
                rlvaAllowsRez = rlvaAllowsRez,
                rlvaAllowsShare = rlvaAllowsShare,
                rlvaAllowsViewNote = rlvaAllowsViewNote,
                rlvaAllowsViewScript = rlvaAllowsViewScript,
                activeWornItemIds = activeWornItemIds,
                isSecondLifeGrid = !isOpenSimGrid,
                allowNoCopyRestoreToWorld = host.session.allowNoCopyRezRestoreToWorld,
            )
        }
    }
    val caps = remember(
        inv,
        target,
        itemEligibility,
        rlvaAllowsRez,
        rlvaAllowsShare,
        activeWornItemIds,
        isOpenSimGrid,
        host.session.allowNoCopyRezRestoreToWorld,
    ) {
        itemEligibility?.capabilities ?: InventoryActionLogic.capabilitiesFor(
            state = inv,
            target = target,
            rlvaAllowsRez = rlvaAllowsRez,
            rlvaAllowsShare = rlvaAllowsShare,
            activeWornItemIds = activeWornItemIds,
            isSecondLifeGrid = !isOpenSimGrid,
            allowNoCopyRestoreToWorld = host.session.allowNoCopyRezRestoreToWorld,
        )
    }
    val wornHeaderEntry = (target as? InventoryTarget.Item)?.let { t ->
        val targetId = inv.linkTargetId(t.item)
        wornWearables.values.asSequence().flatten().firstOrNull { it.itemId == t.item.id || it.itemId == targetId }
    }
    val isAttachedItem = (target as? InventoryTarget.Item)?.let { t ->
        InventoryActionLogic.isItemAttached(t.item, inv, wornAttachmentIds)
    } ?: false
    val isActiveGesture = (target as? InventoryTarget.Item)?.let { t ->
        val targetId = inv.linkTargetId(t.item)
        inv.effectiveAssetType(t.item) == InventoryActionLogic.ASSET_GESTURE &&
            activeGestures.any { it.itemId == t.item.id || it.itemId == targetId }
    } ?: false
    val headerIcon = when (target) {
        is InventoryTarget.Folder -> LinkpointIcons.Inventory.Folder

        is InventoryTarget.Item -> when (inv.effectiveAssetType(target.item)) {
            InventoryActionLogic.ASSET_TEXTURE -> LinkpointIcons.Inventory.Texture

            InventoryActionLogic.ASSET_CALLING_CARD -> LinkpointIcons.Avatar.Badge

            InventoryActionLogic.ASSET_LANDMARK -> LinkpointIcons.World.LocationPlace

            InventoryActionLogic.ASSET_NOTECARD -> LinkpointIcons.Inventory.Notecard

            InventoryActionLogic.ASSET_SCRIPT -> LinkpointIcons.Inventory.LslScript

            InventoryActionLogic.ASSET_SOUND -> LinkpointIcons.Media.VolumeOn

            InventoryActionLogic.ASSET_ANIMATION,
            InventoryActionLogic.ASSET_GESTURE,
            -> LinkpointIcons.Avatar.Animation

            InventoryActionLogic.ASSET_CLOTHING,
            InventoryActionLogic.ASSET_BODY_PART,
            InventoryActionLogic.ASSET_OBJECT,
            InventoryActionLogic.ASSET_MESH,
            -> LinkpointIcons.Avatar.Outfit

            InventoryActionLogic.ASSET_SETTINGS -> LinkpointIcons.World.EnvironmentSun

            InventoryActionLogic.ASSET_MATERIAL -> LinkpointIcons.Layout.Layers

            else -> LinkpointIcons.Inventory.Object
        }
    }
    val sheetCtx = LocalContext.current
    val pendingDropHudConfirmState = remember(target) { mutableStateOf(false) }
    return InventoryActionSheetUiState(
        sheetCtx = sheetCtx,
        isConnected = isConnected,
        mutationGate = mutationGate,
        isOpenSimGrid = isOpenSimGrid,
        suitcaseFolderId = suitcaseFolderId,
        marketplaceListingsFolderId = marketplaceListingsFolderId,
        isMarketplaceMerchantEligible = isMarketplaceMerchantEligible,
        wornWearables = wornWearables,
        wornAttachmentIds = wornAttachmentIds,
        activeGestures = activeGestures,
        favoriteLandmarks = favoriteLandmarks,
        favoriteWearablesSnapshot = favoriteWearablesSnapshot,
        parcel = parcel,
        rlvaEnabled = rlvaEnabled,
        unpackProgress = unpackProgress,
        unpackRunning = unpackRunning,
        isOutfitSwapBusy = isOutfitSwapBusy,
        canMutateOutfit = canMutateOutfit,
        rlvaRestrictions = rlvaRestrictions,
        hasUpdateMaterialCap = hasUpdateMaterialCap,
        inventoryLocked = inventoryLocked,
        envLockedByRlva = envLockedByRlva,
        rlvaAllowsRez = rlvaAllowsRez,
        rlvaAllowsShare = rlvaAllowsShare,
        rlvaAllowsViewTexture = rlvaAllowsViewTexture,
        rlvaAllowsViewNote = rlvaAllowsViewNote,
        rlvaAllowsViewScript = rlvaAllowsViewScript,
        activeWornItemIds = activeWornItemIds,
        itemActionController = itemActionController,
        itemEligibility = itemEligibility,
        caps = caps,
        wornHeaderEntry = wornHeaderEntry,
        isAttachedItem = isAttachedItem,
        isActiveGesture = isActiveGesture,
        headerIcon = headerIcon,
        pendingDropHudConfirmState = pendingDropHudConfirmState,
        onOutfitNotice = onOutfitNotice,
        onOutfitError = onOutfitError,
    )
}
