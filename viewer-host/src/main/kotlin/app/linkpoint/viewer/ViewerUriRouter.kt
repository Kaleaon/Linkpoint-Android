package app.linkpoint.viewer

import android.content.Intent
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.AvatarClassifiedDetail
import app.linkpoint.core.model.EventDirectoryInfo
import app.linkpoint.core.model.ExperienceSummary
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.ParcelDirectoryInfo
import app.linkpoint.core.scene.SharedSpatialPinEntry
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.core.tools.ViewerAgentVerb
import app.linkpoint.core.tools.ViewerGroupVerb
import app.linkpoint.core.tools.ViewerUriAction
import java.util.UUID

/** Pending `secondlife:///app/chat/<channel>/<message>` command awaiting explicit user confirmation. */
data class PendingChatCommand(
    val channel: Int,
    val message: String,
)

/** Pending `linkpoint://routine/<id>` trigger awaiting explicit user confirmation. */
data class PendingRoutineTrigger(
    val routineId: String,
    val triggerSource: TriggerSource = TriggerSource.Uri,
    val routineName: String? = null,
    val routineSummary: String? = null,
    val stepSummaries: List<String> = emptyList(),
    val isBuiltIn: Boolean = false,
)

/** Loading/loaded/error state for the in-app Group Inspector opened from a viewer URI. */
sealed class UriGroupInspectorState {
    data class Loading(
        val groupId: UUID,
    ) : UriGroupInspectorState()

    data class Loaded(
        val profile: GroupProfile,
    ) : UriGroupInspectorState()

    data class Error(
        val groupId: UUID,
        val message: String,
    ) : UriGroupInspectorState()
}

/** Loading/loaded/error state for the in-app Parcel Inspector opened from a viewer URI. */
sealed class UriParcelInspectorState {
    data class Loading(
        val parcelId: UUID,
    ) : UriParcelInspectorState()

    data class Loaded(
        val info: ParcelDirectoryInfo,
    ) : UriParcelInspectorState()

    data class Error(
        val parcelId: UUID,
        val message: String,
    ) : UriParcelInspectorState()
}

/** Pending sensitive agent action URI (`pay`, `offerteleport`, `requestfriend`, `removefriend`, `mute`, `unmute`) awaiting confirmation. */
data class PendingUriAgentAction(
    val agentId: UUID,
    val verb: ViewerAgentVerb,
    val sourceLabel: String? = null,
)

/** Info sheet payload opened from a `secondlife:///app/objectim/<uuid>?...` link. */
data class PendingObjectImInfo(
    val objectId: UUID,
    val name: String,
    val ownerId: UUID?,
    val slurl: SlurlDestination?,
    val rawSlurl: String?,
    val groupOwned: Boolean,
    val sourceLabel: String? = null,
)

/** Loading/loaded/error state for the in-app Experience Inspector opened from a viewer URI. */
sealed class UriExperienceInspectorState {
    data class Loading(
        val experienceId: UUID,
    ) : UriExperienceInspectorState()

    data class Loaded(
        val summary: ExperienceSummary,
    ) : UriExperienceInspectorState()

    data class Error(
        val experienceId: UUID,
        val message: String,
    ) : UriExperienceInspectorState()
}

/** Loading/loaded/error state for the in-app Classified Inspector opened from a viewer URI. */
sealed class UriClassifiedInspectorState {
    data class Loading(
        val classifiedId: UUID,
    ) : UriClassifiedInspectorState()

    data class Loaded(
        val detail: AvatarClassifiedDetail,
    ) : UriClassifiedInspectorState()

    data class Error(
        val classifiedId: UUID,
        val message: String,
    ) : UriClassifiedInspectorState()
}

/** Loading/loaded/error state for the in-app Event Inspector opened from a viewer URI. */
sealed class UriEventInspectorState {
    data class Loading(
        val eventId: Long,
    ) : UriEventInspectorState()

    data class Loaded(
        val info: EventDirectoryInfo,
    ) : UriEventInspectorState()

    data class Error(
        val eventId: Long,
        val message: String,
    ) : UriEventInspectorState()
}

/** Pending `secondlife:///app/pin/...` or `pinpack/...` import awaiting explicit user confirmation. */
data class PendingSpatialPinImport(
    val pins: List<SharedSpatialPinEntry>,
    val packTitle: String? = null,
    val sourceLabel: String? = null,
    val accountScope: String? = null,
    val gridScope: String? = null,
    val requestId: UUID = UUID.randomUUID(),
) {
    /** An explicit foreign or ambiguous port-qualified grid must not be relabeled as local. */
    fun canImportInto(account: String?, grid: String, activeGrid: Grid): Boolean {
        if (accountScope == null || accountScope != account || gridScope != grid) return false
        val authorities = listOf(activeGrid.loginUrl, activeGrid.gridInfoUrl).mapNotNull { url ->
            runCatching { java.net.URI(url).rawAuthority }.getOrNull()
        }
        return pins.all { pin ->
            pin.gridHost == null || authorities.any { it.equals(pin.gridHost, ignoreCase = true) }
        }
    }
}

/** Side-effect sink invoked by [ViewerUriRouter] so routing logic stays unit-testable on the JVM. */
interface ViewerUriRouteTarget {
    val isConnected: Boolean
    val customGrids: List<Grid>

    fun onDisconnectedTeleport(
        destination: SlurlDestination,
        resolvedGridKey: String?,
    )

    fun onConfirmTeleport(destination: SlurlDestination)

    fun onOpenWorldMap(destination: SlurlDestination)

    fun onOpenProfile(agentId: UUID)

    fun onOpenIm(agentId: UUID)

    fun onOpenGroupProfile(groupId: UUID)

    fun onOpenGroupChat(groupId: UUID)

    fun onOpenParcelInfo(parcelId: UUID)

    fun onConfirmChatCommand(
        channel: Int,
        message: String,
    )

    fun onConfirmAgentAction(
        agentId: UUID,
        verb: ViewerAgentVerb,
        sourceLabel: String? = null,
    ) = Unit

    fun onOpenObjectIm(
        action: ViewerUriAction.ObjectIm,
        sourceLabel: String? = null,
    ) = Unit

    fun onSelectInventoryItem(itemId: UUID) = Unit

    fun onOpenExperienceProfile(experienceId: UUID) = Unit

    fun onOpenClassified(classifiedId: UUID) = Unit

    fun onOpenEvent(eventId: Long) = Unit

    fun onUnsupportedAppCommand(command: String) = Unit

    fun onOpenWebUrlCaution(
        url: String,
        host: String,
        sourceLabel: String?,
    )

    fun onLocalRegionPairing(payload: PairingPayload.LocalRegion) = Unit

    fun onRunRoutineTrigger(
        payload: PairingPayload.RoutineTrigger,
        triggerSource: TriggerSource = TriggerSource.Uri,
    ) = Unit

    fun onImportRoutineRecipe(payload: PairingPayload.RoutineRecipe) = Unit

    fun onImportHopTour(payload: PairingPayload.HopTour) = Unit

    fun onImportSpatialPins(
        action: ViewerUriAction.SpatialPinPack,
        sourceLabel: String? = null,
    ) = Unit

    fun onOpenResidentPass(payload: PairingPayload.ResidentPass) {
        onOpenProfile(payload.agentId)
    }

    fun onOpenGroupInvite(payload: PairingPayload.GroupInvite) {
        onOpenGroupProfile(payload.groupId)
    }

    fun onOpenPaymentRequest(payload: PairingPayload.PaymentRequest) = Unit

    fun onDisconnectedPassOrPayment(payload: PairingPayload) = Unit

    fun onRecordBreadcrumb(
        category: String,
        message: String,
    )
}

/**
 * Central URI dispatcher used by both external `ACTION_VIEW` intents (`ViewerHost.handleExternalSlurl`)
 * and inline links tapped in chat, the mini-feed, and group notices.
 */
class ViewerUriRouter(
    private val target: ViewerUriRouteTarget,
) {
    fun route(
        rawUri: String,
        sourceLabel: String? = null,
        triggerSource: TriggerSource? = null,
    ): Boolean {
        val trimmed = rawUri.trim()
        if (trimmed.isEmpty()) return false
        when (val pairing = PairingPayloadCodec.parse(trimmed)) {
            is PairingPayload.LocalRegion -> {
                target.onRecordBreadcrumb("pairing", "Local region pairing URI received: ${pairing.loginUrl}")
                target.onLocalRegionPairing(pairing)
                return true
            }

            is PairingPayload.Slurl -> {
                return routeAction(pairing.action, sourceLabel)
            }

            is PairingPayload.McpClient -> {
                return false
            }

            is PairingPayload.RoutineTrigger -> {
                target.onRecordBreadcrumb(
                    "routine",
                    "Routine trigger URI queued for confirmation: ${pairing.routineId}",
                )
                val resolvedSource = triggerSource
                    ?: sourceLabel?.trim()?.takeIf { it.isNotEmpty() }?.let { TriggerSource.Custom(it) }
                    ?: TriggerSource.Uri
                target.onRunRoutineTrigger(pairing, resolvedSource)
                return true
            }

            is PairingPayload.RoutineRecipe -> {
                target.onRecordBreadcrumb(
                    "routine",
                    "Routine recipe URI received for review: ${pairing.routineName}",
                )
                target.onImportRoutineRecipe(pairing)
                return true
            }

            is PairingPayload.HopTour -> {
                target.onRecordBreadcrumb(
                    "itinerary",
                    "Hop tour URI received: ${pairing.tour.name} (${pairing.tour.stops.size} stops)",
                )
                target.onImportHopTour(pairing)
                return true
            }

            is PairingPayload.ResidentPass -> {
                if (!target.isConnected) {
                    target.onRecordBreadcrumb("pass", "Resident pass queued while disconnected: ${pairing.agentId}")
                    target.onDisconnectedPassOrPayment(pairing)
                    return true
                }
                target.onRecordBreadcrumb("pass", "Resident pass URI received: ${pairing.agentId}")
                target.onOpenResidentPass(pairing)
                return true
            }

            is PairingPayload.GroupInvite -> {
                if (!target.isConnected) {
                    target.onRecordBreadcrumb("pass", "Group invite queued while disconnected: ${pairing.groupId}")
                    target.onDisconnectedPassOrPayment(pairing)
                    return true
                }
                target.onRecordBreadcrumb("pass", "Group invite URI received: ${pairing.groupId}")
                target.onOpenGroupInvite(pairing)
                return true
            }

            is PairingPayload.PaymentRequest -> {
                if (!target.isConnected) {
                    target.onRecordBreadcrumb(
                        "payment",
                        "Payment request queued while disconnected: ${pairing.recipientId} (L$ ${pairing.amountLinden})",
                    )
                    target.onDisconnectedPassOrPayment(pairing)
                    return true
                }
                target.onRecordBreadcrumb(
                    "payment",
                    "Payment request URI opened for review: ${pairing.recipientId} (L$ ${pairing.amountLinden})",
                )
                target.onOpenPaymentRequest(pairing)
                return true
            }

            null -> Unit
        }
        val action = SlurlParser.parseAction(trimmed) ?: return false
        return routeAction(action, sourceLabel)
    }

    /**
     * Routes an incoming `ACTION_NDEF_DISCOVERED` NFC intent containing a URI NDEF record
     * through [PairingPayloadCodec] and [route] identically to `ACTION_VIEW` deep links.
     */
    fun routeNdefIntent(
        intent: Intent,
        sourceLabel: String? = null,
        triggerSource: TriggerSource = TriggerSource.Nfc,
    ): Boolean {
        val uri = NfcPairingHelper.extractUriFromNdefIntent(intent) ?: return false
        return route(
            rawUri = uri,
            sourceLabel = sourceLabel ?: "NFC",
            triggerSource = triggerSource,
        )
    }

    fun routeAction(
        action: ViewerUriAction,
        sourceLabel: String? = null,
    ): Boolean {
        return when (action) {
            is ViewerUriAction.Teleport -> {
                routeLocation(action.destination)
            }

            is ViewerUriAction.WorldMap -> {
                routeWorldMap(action.destination)
            }

            is ViewerUriAction.Agent -> {
                if (!target.isConnected) return false
                target.onRecordBreadcrumb("uri", "Agent URI (${action.verb.name.lowercase()}): ${action.agentId}")
                when (action.verb) {
                    ViewerAgentVerb.ABOUT,
                    ViewerAgentVerb.INSPECT,
                    ViewerAgentVerb.MENTION,
                    ViewerAgentVerb.COMPLETE_NAME,
                    ViewerAgentVerb.LEGACY_NAME,
                    ViewerAgentVerb.DISPLAY_NAME,
                    ViewerAgentVerb.USERNAME,
                    -> target.onOpenProfile(action.agentId)

                    ViewerAgentVerb.IM -> target.onOpenIm(action.agentId)

                    ViewerAgentVerb.PAY,
                    ViewerAgentVerb.OFFER_TELEPORT,
                    ViewerAgentVerb.REQUEST_FRIEND,
                    ViewerAgentVerb.REMOVE_FRIEND,
                    ViewerAgentVerb.MUTE,
                    ViewerAgentVerb.UNMUTE,
                    -> target.onConfirmAgentAction(action.agentId, action.verb, sourceLabel)
                }
                true
            }

            is ViewerUriAction.Group -> {
                if (!target.isConnected) return false
                target.onRecordBreadcrumb("uri", "Group URI (${action.verb.name.lowercase()}): ${action.groupId}")
                when (action.verb) {
                    ViewerGroupVerb.ABOUT, ViewerGroupVerb.INSPECT -> target.onOpenGroupProfile(action.groupId)
                    ViewerGroupVerb.CHAT -> target.onOpenGroupChat(action.groupId)
                }
                true
            }

            is ViewerUriAction.Parcel -> {
                if (!target.isConnected) return false
                target.onRecordBreadcrumb("uri", "Parcel URI: ${action.parcelId}")
                target.onOpenParcelInfo(action.parcelId)
                true
            }

            is ViewerUriAction.Chat -> {
                if (!target.isConnected) return false
                target.onRecordBreadcrumb("uri", "Chat command URI queued for confirmation on ch ${action.channel}")
                target.onConfirmChatCommand(action.channel, action.message)
                true
            }

            is ViewerUriAction.ObjectIm -> {
                if (!target.isConnected) return false
                target.onRecordBreadcrumb("uri", "ObjectIM URI opened: ${action.objectId}")
                target.onOpenObjectIm(action, sourceLabel)
                true
            }

            is ViewerUriAction.Inventory -> {
                if (!target.isConnected) return false
                target.onRecordBreadcrumb("uri", "Inventory select URI: ${action.itemId}")
                target.onSelectInventoryItem(action.itemId)
                true
            }

            is ViewerUriAction.Experience -> {
                if (!target.isConnected) return false
                target.onRecordBreadcrumb("uri", "Experience profile URI: ${action.experienceId}")
                target.onOpenExperienceProfile(action.experienceId)
                true
            }

            is ViewerUriAction.Region -> {
                routeWorldMap(action.destination)
            }

            is ViewerUriAction.Place -> {
                if (!target.isConnected) return false
                target.onRecordBreadcrumb("uri", "Place URI: ${action.placeId}")
                target.onOpenParcelInfo(action.placeId)
                true
            }

            is ViewerUriAction.Classified -> {
                if (!target.isConnected) return false
                target.onRecordBreadcrumb("uri", "Classified URI: ${action.classifiedId}")
                target.onOpenClassified(action.classifiedId)
                true
            }

            is ViewerUriAction.Event -> {
                if (!target.isConnected) return false
                target.onRecordBreadcrumb("uri", "Event URI: ${action.eventId}")
                target.onOpenEvent(action.eventId)
                true
            }

            is ViewerUriAction.SpatialPinPack -> {
                target.onRecordBreadcrumb(
                    "uri",
                    "Spatial pin URI received (${action.pins.size} pins)",
                )
                target.onImportSpatialPins(action, sourceLabel)
                true
            }

            is ViewerUriAction.UnsupportedAppCommand -> {
                target.onRecordBreadcrumb("uri", "Unsupported app URI command: ${action.command}")
                target.onUnsupportedAppCommand(action.command)
                true
            }

            is ViewerUriAction.WebUrl -> {
                target.onRecordBreadcrumb("uri", "Web URL caution modal opened for host: ${action.host}")
                target.onOpenWebUrlCaution(action.url, action.host, sourceLabel)
                true
            }
        }
    }

    private fun routeLocation(destination: SlurlDestination): Boolean {
        target.onRecordBreadcrumb("slurl", "SLurl received: ${destination.toDisplayLabel()}")
        if (!target.isConnected) {
            val resolvedGridKey = SlurlParser.resolveGridKey(destination.gridHost, target.customGrids)
            target.onDisconnectedTeleport(destination, resolvedGridKey)
        } else {
            target.onConfirmTeleport(destination)
        }
        return true
    }

    private fun routeWorldMap(destination: SlurlDestination): Boolean {
        target.onRecordBreadcrumb("slurl", "World map SLurl received: ${destination.toDisplayLabel()}")
        if (!target.isConnected) {
            val resolvedGridKey = SlurlParser.resolveGridKey(destination.gridHost, target.customGrids)
            target.onDisconnectedTeleport(destination, resolvedGridKey)
        } else {
            target.onOpenWorldMap(destination)
        }
        return true
    }
}
