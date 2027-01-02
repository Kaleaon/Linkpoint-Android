package app.linkpoint.viewer

import app.linkpoint.core.mcp.AutomationContextSnapshot
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.NetworkTransport
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.ui.BuildStudioTab
import java.util.Locale
import java.util.UUID

/**
 * One-shot cross-screen request to switch to Inventory, resolve [itemId] (optionally as a direct
 * folder via [isFolder], or as a direct item without following links when [followLinks] is false),
 * open its parent folder, scroll to it, and briefly highlight it.
 */
data class PendingInventoryRevealRequest(
    val requestId: Long,
    val itemId: UUID,
    val fallbackName: String? = null,
    val isFolder: Boolean = false,
    val followLinks: Boolean = true,
)

/**
 * One-shot cross-screen request to switch to the Outfits -> Appearance editor, focus
 * [wearableType], and select layer [itemId] when present.
 */
data class PendingWearableEditRequest(
    val requestId: Long,
    val wearableType: WearableType,
    val itemId: UUID? = null,
)

/**
 * One-shot cross-screen request to switch to the World tab, select the live scene object with
 * [localId] in `BuildStudioSheet`, and open it on [initialTab].
 */
data class PendingBuildStudioEditRequest(
    val requestId: Long,
    val localId: Long,
    val initialTab: BuildStudioTab = BuildStudioTab.OBJECT,
)

/**
 * One-shot cross-screen request to switch to the World tab and open `AttachmentFitterStudioSheet`
 * for the live worn attachment with [localId] without routing to `BuildStudioTab.OBJECT`.
 */
data class PendingAttachmentFitterRequest(
    val requestId: Long,
    val localId: Long,
)

/**
 * Distinct desktop build toolbar/menu commands routed from `DesktopChrome` to `WorldScreen`
 * and `BuildStudioSheet`.
 */
enum class DesktopBuildCommand {
    TOGGLE_BUILD_TOOLS,
    MODE_FOCUS,
    MODE_MOVE,
    MODE_ROTATE,
    MODE_STRETCH,
    UNDO,
    REDO,
}

/**
 * One-shot desktop build command queued on [ViewerHost] for consumption by `WorldScreen`
 * or `BuildStudioSheet`.
 */
data class PendingDesktopBuildCommand(
    val requestId: Long,
    val command: DesktopBuildCommand,
)

/**
 * Live Build Studio undo/redo availability reported by `BuildStudioSheet` so the desktop
 * `Edit` menu can enable or disable Undo/Redo accurately.
 */
data class BuildUndoRedoAvailability(
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
)

fun buildAutomationContextSnapshot(
    regionName: String? = null,
    regionHandle: Long? = null,
    regionAccess: Int? = null,
    parcelLocalId: Int? = null,
    parcelName: String? = null,
    powerState: app.linkpoint.viewer.world.DevicePowerState = app.linkpoint.viewer.world.DevicePowerState(),
    appInForeground: Boolean = true,
    gridScope: String? = null,
    bluetoothAudioConnected: Boolean = false,
    bluetoothAudioDeviceLabel: String? = null,
    networkTransport: NetworkTransport = NetworkTransport.NONE,
    carModeActive: Boolean = false,
    nearbyAvatars: List<NearbyAvatar> = emptyList(),
    friends: List<Friend> = emptyList(),
    contactSetState: ContactSetState = ContactSetState.EMPTY,
    localMinuteOfDay: Int? = null,
    localDayOfWeek: Int? = null,
): AutomationContextSnapshot {
    val nearbyFriendIds: Set<String>
    val nearbyFriendNames: Set<String>
    val onlineFriendIds: Set<String>
    val onlineFriendNames: Set<String>
    val nearbyContactSetMemberIds: Map<String, Set<String>>
    val onlineContactSetMemberIds: Map<String, Set<String>>
    val nearbyContactSetIds: Set<String>
    val onlineContactSetIds: Set<String>

    if (nearbyAvatars.isEmpty() && friends.isEmpty()) {
        nearbyFriendIds = emptySet()
        nearbyFriendNames = emptySet()
        onlineFriendIds = emptySet()
        onlineFriendNames = emptySet()
        nearbyContactSetMemberIds = emptyMap()
        onlineContactSetMemberIds = emptyMap()
        nearbyContactSetIds = emptySet()
        onlineContactSetIds = emptySet()
    } else {
        val friendById = friends.associateBy { it.id.toString().lowercase(Locale.ROOT) }
        val nearbyIds = nearbyAvatars.mapTo(HashSet(nearbyAvatars.size)) { it.id.toString().lowercase(Locale.ROOT) }
        nearbyFriendIds = nearbyIds.filterTo(HashSet()) { it in friendById }
        nearbyFriendNames = nearbyFriendIds.mapNotNullTo(HashSet()) { id ->
            friendById[id]?.name?.trim()?.takeIf { it.isNotEmpty() }
        }
        val onlineFriends = friends.filter { it.online == true }
        onlineFriendIds = onlineFriends.mapTo(HashSet(onlineFriends.size)) { it.id.toString().lowercase(Locale.ROOT) }
        onlineFriendNames = onlineFriends.mapNotNullTo(HashSet()) { friend ->
            friend.name?.trim()?.takeIf { it.isNotEmpty() }
        }
        nearbyContactSetMemberIds = buildMap<String, Set<String>> {
            for (set in contactSetState.sets) {
                val matched = set.memberIds
                    .map { it.lowercase(Locale.ROOT) }
                    .filterTo(HashSet()) { it in nearbyIds }
                if (matched.isNotEmpty()) {
                    put(set.id, matched)
                }
            }
        }
        onlineContactSetMemberIds = buildMap<String, Set<String>> {
            for (set in contactSetState.sets) {
                val matched = set.memberIds
                    .map { it.lowercase(Locale.ROOT) }
                    .filterTo(HashSet()) { it in onlineFriendIds }
                if (matched.isNotEmpty()) {
                    put(set.id, matched)
                }
            }
        }
        nearbyContactSetIds = nearbyContactSetMemberIds.keys.toHashSet()
        onlineContactSetIds = onlineContactSetMemberIds.keys.toHashSet()
    }

    return AutomationContextSnapshot(
        regionName = regionName,
        regionHandle = regionHandle,
        regionMaturity = MapTiles.ratingKind(regionAccess),
        parcelLocalId = parcelLocalId,
        parcelName = parcelName,
        batteryPercent = powerState.batteryPercent,
        isCharging = powerState.isCharging,
        batterySaverActive = powerState.effectiveBatterySaver,
        thermalThrottlingActive = powerState.isThermalProtectionActive,
        appInForeground = appInForeground,
        gridScope = gridScope,
        bluetoothAudioConnected = bluetoothAudioConnected,
        bluetoothAudioDeviceLabel = bluetoothAudioDeviceLabel,
        networkTransport = networkTransport,
        carModeActive = carModeActive,
        nearbyAvatarCount = nearbyAvatars.size,
        nearbyFriendIds = nearbyFriendIds,
        nearbyFriendNames = nearbyFriendNames,
        onlineFriendIds = onlineFriendIds,
        onlineFriendNames = onlineFriendNames,
        nearbyContactSetIds = nearbyContactSetIds,
        onlineContactSetIds = onlineContactSetIds,
        nearbyContactSetMemberIds = nearbyContactSetMemberIds,
        onlineContactSetMemberIds = onlineContactSetMemberIds,
        localMinuteOfDay = localMinuteOfDay,
        localDayOfWeek = localDayOfWeek,
    )
}
