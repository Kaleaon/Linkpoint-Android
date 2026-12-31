package app.linkpoint.viewer.ui

import android.content.Context
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.BuyObjectResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.util.UUID

/** Outcome of a shared object inspector action for inline status reporting. */
data class ObjectInspectorActionOutcome(
    val message: String,
    val isError: Boolean = false,
)

/** Shared object action helpers used by both `area_search_inspect_panel` and `ObjectsDetailInspector`. */
object ObjectInspectorActions {

    fun buildPaymentTarget(
        targetId: UUID,
        displayName: String,
        localId: Long,
        isAvatar: Boolean,
        ownerId: UUID?,
    ): PaymentTarget = if (isAvatar) {
        PaymentTarget.Resident(targetId, displayName)
    } else {
        PaymentTarget.InWorldObject(
            id = targetId,
            name = displayName,
            localId = localId,
            ownerId = ownerId,
        )
    }

    fun openPaymentModal(
        host: ViewerHost,
        targetId: UUID,
        displayName: String,
        localId: Long,
        isAvatar: Boolean,
        ownerId: UUID?,
    ) {
        host.openPaymentModal(
            buildPaymentTarget(
                targetId = targetId,
                displayName = displayName,
                localId = localId,
                isAvatar = isAvatar,
                ownerId = ownerId,
            ),
        )
    }

    fun buildCameraFocusTarget(
        fallbackPosition: Vec3,
        localId: Long,
        fullId: UUID?,
        displayName: String,
    ): CameraFocusTarget = CameraFocusTarget(
        fallbackPosition = fallbackPosition,
        localId = localId,
        fullId = fullId,
        displayName = displayName,
    )

    fun focusCamera(
        host: ViewerHost,
        fallbackPosition: Vec3,
        localId: Long,
        fullId: UUID?,
        displayName: String,
    ) {
        host.focusCameraTarget.value = buildCameraFocusTarget(
            fallbackPosition = fallbackPosition,
            localId = localId,
            fullId = fullId,
            displayName = displayName,
        )
    }

    fun openOwnerProfile(
        host: ViewerHost,
        ownerId: UUID?,
        ownerName: String,
    ) {
        val id = ownerId ?: return
        host.openProfile(id, ownerName)
    }

    fun resetScripts(
        session: ViewerSession,
        context: Context,
        targetId: UUID,
        scripts: List<TaskInventoryItem>,
        disconnectedMsg: String,
    ): ObjectInspectorActionOutcome {
        if (session.state.value != ConnectionState.CONNECTED) {
            return ObjectInspectorActionOutcome(message = disconnectedMsg, isError = true)
        }
        if (scripts.isEmpty()) {
            return ObjectInspectorActionOutcome(
                message = context.getString(ViewerResourceBridge.stringResByName("world_inspector_status_no_scripts", "No scripts found in object")),
                isError = false,
            )
        }
        var resetCount = 0
        for (script in scripts) {
            if (!session.resetScript(targetId, script.itemId)) {
                return ObjectInspectorActionOutcome(
                    message = context.getString(ViewerResourceBridge.stringResByName("core_notice_rlva_edit_restricted", "Editing objects is blocked by RLVa restrictions.")),
                    isError = true,
                )
            }
            resetCount++
        }
        return ObjectInspectorActionOutcome(
            message = context.resources.getQuantityString(
                ViewerResourceBridge.pluralResByName("world_inspector_status_scripts_reset", "Reset %1\$d script", "Reset %1\$d scripts"),
                resetCount,
                resetCount,
            ),
            isError = false,
        )
    }

    fun derenderTemporary(
        host: ViewerHost,
        context: Context,
        targetId: UUID,
        displayName: String,
        isAvatar: Boolean,
    ): ObjectInspectorActionOutcome? {
        val type = if (isAvatar) AssetBlacklistType.AVATAR else AssetBlacklistType.OBJECT
        return if (host.derenderTemporary(targetId, displayName, type)) {
            ObjectInspectorActionOutcome(
                message = context.getString(ViewerResourceBridge.stringResByName("world_inspector_status_derendered", "Derendered %1\$s"), displayName),
                isError = false,
            )
        } else {
            null
        }
    }

    fun derenderPermanent(
        host: ViewerHost,
        context: Context,
        targetId: UUID,
        displayName: String,
        isAvatar: Boolean,
    ): ObjectInspectorActionOutcome? {
        val type = if (isAvatar) AssetBlacklistType.AVATAR else AssetBlacklistType.OBJECT
        return if (host.derenderPermanent(targetId, displayName, type)) {
            ObjectInspectorActionOutcome(
                message = context.getString(ViewerResourceBridge.stringResByName("world_inspector_status_derendered", "Derendered %1\$s"), displayName),
                isError = false,
            )
        } else {
            null
        }
    }

    suspend fun buyObject(
        session: ViewerSession,
        context: Context,
        localId: Long,
        fullId: UUID?,
        displayName: String,
        saleType: Int,
        salePrice: Int,
        disconnectedMsg: String,
    ): ObjectInspectorActionOutcome {
        if (session.state.value != ConnectionState.CONNECTED) {
            return ObjectInspectorActionOutcome(message = disconnectedMsg, isError = true)
        }
        return try {
            when (
                val result = session.buyObjectAsync(
                    localId = localId,
                    saleType = saleType,
                    salePrice = salePrice,
                    objectName = displayName,
                    objectId = fullId,
                )
            ) {
                is BuyObjectResult.Sent -> ObjectInspectorActionOutcome(
                    message = context.getString(
                        ViewerResourceBridge.stringResByName("commerce_area_search_bulk_status_purchased", "Purchased %1\$s for %2\$s"),
                        displayName,
                        LocaleFormatters.formatLinden(salePrice),
                    ),
                    isError = false,
                )

                is BuyObjectResult.InsufficientBalance -> ObjectInspectorActionOutcome(
                    message = context.getString(
                        ViewerResourceBridge.stringResByName("commerce_object_buy_insufficient_balance", "Insufficient balance: you need %1\$s but have %2\$s."),
                        LocaleFormatters.formatLinden(result.price),
                        LocaleFormatters.formatLinden(result.balance),
                    ),
                    isError = true,
                )

                is BuyObjectResult.InvalidSale -> ObjectInspectorActionOutcome(
                    message = result.formatLocalized(context),
                    isError = true,
                )

                is BuyObjectResult.BlockedByRlva -> ObjectInspectorActionOutcome(
                    message = result.typedReason.formatLocalized(context),
                    isError = true,
                )

                BuyObjectResult.Disconnected -> ObjectInspectorActionOutcome(
                    message = disconnectedMsg,
                    isError = true,
                )
            }
        } catch (_: IllegalStateException) {
            ObjectInspectorActionOutcome(message = disconnectedMsg, isError = true)
        }
    }
}
