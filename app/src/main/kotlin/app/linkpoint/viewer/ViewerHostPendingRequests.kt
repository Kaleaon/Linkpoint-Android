package app.linkpoint.viewer

import app.linkpoint.core.mcp.AutomationContextSnapshot
import app.linkpoint.core.model.WearableType
import app.linkpoint.viewer.ui.BuildStudioTab
import java.util.UUID

/**
 * One-shot cross-screen request to switch to Inventory, resolve [itemId] to its original item
 * (following links), open its parent folder, scroll to it, and briefly highlight it.
 */
data class PendingInventoryRevealRequest(
    val requestId: Long,
    val itemId: UUID,
    val fallbackName: String? = null,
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

internal fun buildAutomationContextSnapshot(
    regionName: String? = null,
    regionHandle: Long? = null,
    parcelLocalId: Int? = null,
    parcelName: String? = null,
    powerState: app.linkpoint.viewer.world.DevicePowerState = app.linkpoint.viewer.world.DevicePowerState(),
    appInForeground: Boolean = true,
    gridScope: String? = null,
    carModeActive: Boolean = false,
): AutomationContextSnapshot = AutomationContextSnapshot(
    regionName = regionName,
    regionHandle = regionHandle,
    parcelLocalId = parcelLocalId,
    parcelName = parcelName,
    batterySaverActive = powerState.effectiveBatterySaver,
    thermalThrottlingActive = powerState.isThermalProtectionActive,
    appInForeground = appInForeground,
    gridScope = gridScope,
    carModeActive = carModeActive,
)
