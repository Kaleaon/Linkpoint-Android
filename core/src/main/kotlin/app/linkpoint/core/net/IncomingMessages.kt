package app.linkpoint.core.net

import app.linkpoint.core.model.AvatarClassifiedDetail
import app.linkpoint.core.model.AvatarClassifiedSummary
import app.linkpoint.core.model.AvatarGroupEntry
import app.linkpoint.core.model.AvatarPickDetail
import app.linkpoint.core.model.AvatarPickSummary
import app.linkpoint.core.model.DirClassifiedResult
import app.linkpoint.core.model.DirEventResult
import app.linkpoint.core.model.DirGroupResult
import app.linkpoint.core.model.DirLandResult
import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.core.model.DirPlaceResult
import app.linkpoint.core.model.EstateCovenantInfo
import app.linkpoint.core.model.EstateOwnerReply
import app.linkpoint.core.model.EventDirectoryInfo
import app.linkpoint.core.model.GroupAccountDetails
import app.linkpoint.core.model.GroupAccountSummary
import app.linkpoint.core.model.GroupAccountTransactions
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupMember
import app.linkpoint.core.model.GroupNoticeSummary
import app.linkpoint.core.model.GroupParcelInfo
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.GroupRoleMemberPair
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.LandStatEntry
import app.linkpoint.core.model.LandStatReportType
import app.linkpoint.core.model.MeanCollisionEntry
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ParcelAccessEntry
import app.linkpoint.core.model.ParcelDirectoryInfo
import app.linkpoint.core.model.ParcelObjectOwner
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.Vec4
import java.util.UUID

/** Maximum bytes accepted for a single `ParcelOverlay` chunk payload (clamps malformed/varregion packets). */
internal const val MAX_PARCEL_OVERLAY_CHUNK_BYTES = 4096

/** Fixed payload length of `EffectLookAt` `TypeData`: SourceID(16) + TargetID(16) + Offset(24) + LookAtType(1). */
internal const val LOOK_AT_TYPE_DATA_BYTES = 57

/** Fixed payload length of `EffectPointAt` `TypeData`: SourceID(16) + TargetID(16) + Offset(24) + PointAtType(1). */
internal const val POINT_AT_TYPE_DATA_BYTES = 57

/** Default white opaque ARGB color for outgoing `ViewerEffect` blocks. */
internal const val DEFAULT_VIEWER_EFFECT_COLOR_ARGB = 0xFFFFFFFF.toInt()

/** Decoded `EffectLookAt` (`type = 8`) `TypeData` payload. */
data class ViewerEffectLookAtData(
    val sourceId: UUID,
    val targetId: UUID,
    val targetOffsetX: Double,
    val targetOffsetY: Double,
    val targetOffsetZ: Double,
    val lookAtType: Int,
)

/** Decoded `EffectPointAt` (`type = 9`) `TypeData` payload. */
data class ViewerEffectPointAtData(
    val sourceId: UUID,
    val targetId: UUID,
    val targetOffsetX: Double,
    val targetOffsetY: Double,
    val targetOffsetZ: Double,
    val pointAtType: Int,
)

/** Single `Effect` block inside a `ViewerEffect` (`Medium 17`) UDP message. */
data class ViewerEffectEntry(
    val effectId: UUID,
    val agentId: UUID,
    val type: Int,
    val duration: Float,
    val colorArgb: Int,
    val typeData: ByteArray,
    val lookAt: ViewerEffectLookAtData? = null,
    val pointAt: ViewerEffectPointAtData? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ViewerEffectEntry) return false
        return effectId == other.effectId &&
            agentId == other.agentId &&
            type == other.type &&
            duration == other.duration &&
            colorArgb == other.colorArgb &&
            typeData.contentEquals(other.typeData) &&
            lookAt == other.lookAt &&
            pointAt == other.pointAt
    }

    override fun hashCode(): Int {
        var result = effectId.hashCode()
        result = 31 * result + agentId.hashCode()
        result = 31 * result + type
        result = 31 * result + duration.hashCode()
        result = 31 * result + colorArgb
        result = 31 * result + typeData.contentHashCode()
        result = 31 * result + (lookAt?.hashCode() ?: 0)
        result = 31 * result + (pointAt?.hashCode() ?: 0)
        return result
    }
}

/** A message ready to be sent on a circuit. */
class Outgoing(val id: Int, val body: ByteArray, val reliable: Boolean, val zeroCoded: Boolean = false)

/** Messages the viewer receives, decoded. Anything not listed arrives as [Unhandled]. */
sealed class Incoming {
    data class ChatFromSimulator(
        val fromName: String,
        val sourceId: UUID,
        val ownerId: UUID,
        val sourceType: Int,
        val chatType: Int,
        val audible: Int,
        val position: FloatArray,
        val message: String,
    ) : Incoming()

    data class InstantMessage(
        val fromGroup: Boolean,
        val fromAgentId: UUID,
        val toAgentId: UUID,
        val regionId: UUID,
        val position: FloatArray,
        val offline: Int,
        val dialog: Int,
        val sessionId: UUID,
        val timestamp: Long,
        val fromName: String,
        val message: String,
        val binaryBucket: ByteArray,
    ) : Incoming()

    data class RegionHandshake(
        val regionName: String,
        val simAccess: Int,
        val regionFlags: Long,
        val waterHeight: Float,
        val regionId: UUID?,
        /** The four terrain detail texture ids, lowest layer first, or empty if the block was short. */
        val terrainDetail: List<UUID> = emptyList(),
        /** Terrain start heights and height ranges at the SW, SE, NW, NE corners (message order 00, 01, 10, 11). */
        val terrainStartHeights: FloatArray? = null,
        val terrainHeightRanges: FloatArray? = null,
        val simOwner: UUID? = null,
        val isEstateManager: Boolean = false,
        /** Optional four glTF 2.0 PBR terrain material asset UUIDs (null where a layer uses legacy diffuse). */
        val terrainMaterialIds: List<UUID?> = emptyList(),
        /** Optional per-layer UV transforms for PBR terrain layers (identity when absent). */
        val terrainMaterialTransforms: List<TextureTransform> = emptyList(),
        /** Optional 64-bit extended region flags from `RegionInfo4`. */
        val regionFlagsExtended: Long = 0L,
    ) : Incoming()

    /** RegionInfo (Low 142): live simulator region & estate metadata reply. */
    data class RegionInfo(
        val simName: String,
        val estateId: Long,
        val parentEstateId: Long,
        val regionFlags: Long,
        val simAccess: Int,
        val maxAgents: Int,
        val billableFactor: Float,
        val objectBonusFactor: Float,
        val waterHeight: Float,
        val terrainRaiseLimit: Float,
        val terrainLowerLimit: Float,
        val pricePerMeter: Int,
        val redirectGridX: Int,
        val redirectGridY: Int,
        val useEstateSun: Boolean,
        val sunHour: Float,
        val productSku: String = "",
        val productName: String = "",
        val maxAgents32: Int = 0,
        val hardMaxAgents: Int = 0,
        val hardMaxObjects: Int = 0,
        val regionFlagsExtended: Long = 0L,
    ) : Incoming() {
        val effectiveMaxAgents: Int get() = if (maxAgents32 > 0) maxAgents32 else maxAgents
    }
    data class TerrainLayer(val type: Int, val data: ByteArray) : Incoming()
    data class AvatarProperties(
        val avatarId: UUID,
        val imageId: UUID,
        val partnerId: UUID,
        val aboutText: String,
        val bornOn: String,
        val profileUrl: String,
        val flags: Long,
        val flImageId: UUID = Messages.NULL_UUID,
        val flAboutText: String = "",
    ) : Incoming()

    /** AvatarGroupsReply (Low 173): public groups displayed on a resident's profile. */
    data class AvatarGroupsReply(
        val avatarId: UUID,
        val groups: List<AvatarGroupEntry>,
        val listInProfile: Boolean = true,
    ) : Incoming()

    /** UserInfoReply (Low 400): server-stored account privacy preferences and registered email. */
    data class UserInfoReply(
        val agentId: UUID,
        val imViaEmail: Boolean,
        val directoryVisibility: String,
        val email: String,
    ) : Incoming()

    /** AvatarAppearance (Low 158): baked texture entry, visual shape parameters, hover offset, and attachments for an avatar. */
    data class AvatarAppearance(
        val avatarId: UUID,
        val isTrial: Boolean,
        val textureEntry: ByteArray,
        val visualParams: ByteArray,
        val appearanceVersion: Int = 0,
        val cofVersion: Int = 0,
        val hoverHeight: Vec3 = Vec3.ZERO,
        val attachments: List<Pair<UUID, Int>> = emptyList(),
        val hasHoverHeight: Boolean = false,
        val hasAttachmentBlock: Boolean = false,
    ) : Incoming()

    /** AvatarAnimation (High 20): active animation UUIDs, sequence IDs, and source object UUIDs currently animating an avatar. */
    data class AvatarAnimation(
        val avatarId: UUID,
        val animations: List<UUID>,
        val animationSources: List<UUID> = emptyList(),
        val animationSequences: List<Pair<UUID, Int>> = animations.map { it to 0 },
        val animationSourcesComplete: Boolean = false,
    ) : Incoming()

    /** ObjectAnimation (High 30): active animation UUIDs and sequence IDs currently animating an Animesh object. */
    data class ObjectAnimation(
        val objectId: UUID,
        val animations: List<UUID>,
        val animationSequences: List<Pair<UUID, Int>> = animations.map { it to 0 },
    ) : Incoming()

    /** AvatarSitResponse (High 21): simulator reply to AgentRequestSit with target, autopilot, sit transform, and camera offsets. */
    data class AvatarSitResponse(
        val targetId: UUID,
        val autoPilot: Boolean,
        val sitPosition: Vec3,
        val sitRotation: Quat,
        val cameraEyeOffset: Vec3,
        val cameraAtOffset: Vec3,
        val forceMouselook: Boolean,
    ) : Incoming()

    /** AgentWearablesUpdate (Low 382): active wearable slots (body parts & clothing) reported by the simulator. */
    data class AgentWearablesUpdate(
        val agentId: UUID,
        val sessionId: UUID,
        val serialNum: Long,
        val wearables: List<WornWearable>,
    ) : Incoming()

    /** RebakeAvatarTextures (Low 87): simulator request to rebake a specific baked texture UUID on legacy grids. */
    data class RebakeAvatarTextures(
        val textureId: UUID,
    ) : Incoming()

    /** Single cached bake slot returned in `AgentCachedTextureResponse` (Low 385). */
    data class CachedTextureEntry(
        val textureIndex: Int,
        val textureId: UUID,
        val hostName: String = "",
    )

    /** AgentCachedTextureResponse (Low 385): simulator reply mapping bake indices to cached texture UUIDs. */
    data class AgentCachedTextureResponse(
        val agentId: UUID,
        val sessionId: UUID,
        val serialNum: Int,
        val wearables: List<CachedTextureEntry>,
    ) : Incoming()
    data class AgentMovementComplete(val position: FloatArray, val lookAt: FloatArray, val regionHandle: Long) : Incoming()
    data class OnlineStatus(val ids: List<UUID>, val online: Boolean) : Incoming()

    /** FindAgent (Low 256): simulator reply with a tracked friend's global X/Y coordinates (or 0.0, 0.0 when unavailable). */
    data class FindAgent(
        val hunterId: UUID,
        val preyId: UUID,
        val globalX: Double,
        val globalY: Double,
    ) : Incoming()
    data class UuidNames(val names: List<Triple<UUID, String, String>>) : Incoming()
    data class UuidGroupNames(val names: List<Pair<UUID, String>>) : Incoming()
    data class AgentGroupData(val agentId: UUID, val groups: List<GroupInfo>) : Incoming()
    data class CoarseLocations(val locations: List<IntArray>, val youIndex: Int, val ids: List<UUID>) : Incoming()
    data class MoneyBalance(
        val balance: Int,
        val success: Boolean,
        val description: String,
        val transactionId: UUID = UUID(0, 0),
        val transactionType: Int = 0,
        val sourceId: UUID = UUID(0, 0),
        val destId: UUID = UUID(0, 0),
        val amount: Int = 0,
        val itemDescription: String = "",
        val squareMetersCredit: Int = 0,
        val squareMetersCommitted: Int = 0,
    ) : Incoming()

    /** PayPriceReply (Low 162): configured default L$ pay price and quick-pay button slots for an object. */
    data class PayPriceReply(
        val objectId: UUID,
        val defaultPayPrice: Int,
        val buttons: List<Int>,
    ) : Incoming()

    /** ObjectPropertiesFamily (Medium 10): object name, description, owner, group, permissions, and sale metadata. */
    data class ObjectPropertiesFamily(
        val requestFlags: Long,
        val objectId: UUID,
        val ownerId: UUID,
        val groupId: UUID,
        val name: String,
        val description: String,
        val baseMask: Long = 0L,
        val ownerMask: Long = 0L,
        val groupMask: Long = 0L,
        val everyoneMask: Long = 0L,
        val nextOwnerMask: Long = 0L,
        val saleType: Int = 0,
        val salePrice: Int = 0,
        val lastOwnerId: UUID = UUID(0, 0),
    ) : Incoming()
    data class TeleportStart(val flags: Long) : Incoming()
    data class TeleportProgress(val flags: Long, val message: String) : Incoming()
    data class TeleportFinish(
        val ip: String,
        val port: Int,
        val regionHandle: Long,
        val seedCap: String,
        val simAccess: Int,
        val flags: Long,
    ) : Incoming()
    data class TeleportFailed(val reason: String) : Incoming()
    data class TeleportLocal(val position: FloatArray, val lookAt: FloatArray, val flags: Long) : Incoming()
    data class CrossedRegion(val ip: String, val port: Int, val regionHandle: Long, val seedCap: String, val position: FloatArray, val lookAt: FloatArray) : Incoming()

    /** A one-shot sound played at a place (llTriggerSound, collision sounds, UI sounds from the simulator). */
    data class SoundTrigger(val soundId: UUID, val ownerId: UUID, val objectId: UUID, val parentId: UUID, val regionHandle: Long, val position: FloatArray, val gain: Float) : Incoming()

    /** A sound attached to an object (llPlaySound / llLoopSound); [flags] are the [app.linkpoint.core.scene.SoundFlags] bits. */
    data class AttachedSound(val soundId: UUID, val objectId: UUID, val ownerId: UUID, val gain: Float, val flags: Int) : Incoming()
    data class AttachedSoundGainChange(val objectId: UUID, val gain: Float) : Incoming()

    /** (objectId, ownerId, soundId) triples the simulator suggests fetching before they are needed. */
    data class PreloadSound(val entries: List<Triple<UUID, UUID, UUID>>) : Incoming()

    /**
     * Decoded `ViewerEffect` (`Medium 17`, NotTrusted, Zerocoded) packet carrying one or more
     * effect blocks (such as `EffectLookAt`, `type = 8`).
     */
    data class ViewerEffect(
        val agentId: UUID,
        val sessionId: UUID,
        val effects: List<ViewerEffectEntry>,
    ) : Incoming()
    data class ParcelMediaUpdate(
        val url: String,
        val mediaId: UUID,
        val autoScale: Boolean,
        val type: String,
        val description: String,
        val width: Int,
        val height: Int,
        val loop: Boolean,
    ) : Incoming()
    data class ParcelMediaCommand(val flags: Long, val command: Long, val time: Float) : Incoming()

    /**
     * A ScriptDialog (Low 190): an object's llDialog / llTextBox prompt. The owner's name
     * travels as separate first/last fields; [buttons] are the labels in wire order, and a
     * label equal to the text-box marker turns the dialog into a text box (see the model).
     * [ownerId] comes from the OwnerData block newer simulators append; null when absent.
     */
    data class ScriptDialog(
        val objectId: UUID,
        val ownerFirstName: String,
        val ownerLastName: String,
        val objectName: String,
        val message: String,
        val channel: Int,
        val imageId: UUID,
        val buttons: List<String>,
        val ownerId: UUID? = null,
    ) : Incoming()

    /**
     * ScriptQuestion (Low 188): a script asking for runtime permissions (`llRequestPermissions`)
     * or Experience permissions (`llRequestExperiencePermissions`, identified by a non-nil
     * trailing `Experience.ExperienceID`).
     */
    data class ScriptQuestion(
        val taskId: UUID,
        val itemId: UUID,
        val objectName: String,
        val objectOwner: String,
        val questions: Int,
        val experienceId: UUID? = null,
    ) : Incoming()

    /** One Data block entry in a ScriptControlChange (Low 189) packet. */
    data class ScriptControlChangeEntry(
        val takeControls: Boolean,
        val controls: Long,
        val passToAgent: Boolean,
    )

    /** ScriptControlChange (Low 189): simulator notification that a script took or released avatar controls. */
    data class ScriptControlChange(
        val entries: List<ScriptControlChangeEntry>,
    ) : Incoming()

    /** One CameraProperty entry in a SetFollowCamProperties (Low 159) packet. */
    data class FollowCamProperty(
        val type: Int,
        val value: Float,
    )

    /** SetFollowCamProperties (Low 159): scripted follow-camera parameter updates keyed by object ID. */
    data class SetFollowCamProperties(
        val objectId: UUID,
        val properties: List<FollowCamProperty>,
    ) : Incoming()

    /** ClearFollowCamProperties (Low 160): clears scripted follow-camera overrides for a specific object. */
    data class ClearFollowCamProperties(
        val objectId: UUID,
    ) : Incoming()

    /** CameraConstraint (High 22): simulator camera collide plane `(nx, ny, nz, d)` where `n · p + d >= 0`. */
    data class CameraConstraint(
        val plane: Vec4,
    ) : Incoming()

    /** AlertMessage (Low 134): simulator broadcast or region alert with optional AlertInfo pairs. */
    data class AlertMessage(
        val message: String,
        val extraParams: List<Pair<String, String>> = emptyList(),
    ) : Incoming()

    /** ParcelOverlay (Low 196): one 1024-byte quadrant (SequenceID 0..3) of the region's 64x64 parcel overlay. */
    data class ParcelOverlay(
        val sequenceId: Int,
        val data: ByteArray,
    ) : Incoming() {
        override fun equals(other: Any?): Boolean = this === other || (
            other is ParcelOverlay &&
                sequenceId == other.sequenceId &&
                data.contentEquals(other.data)
            )

        override fun hashCode(): Int = 31 * sequenceId + data.contentHashCode()
    }

    /** AgentAlertMessage (Low 135): targeted simulator alert for a specific agent, optionally modal. */
    data class AgentAlertMessage(
        val agentId: UUID,
        val modal: Boolean,
        val message: String,
    ) : Incoming()

    /** MeanCollisionAlert (Low 136): bump, llPushObject, or object collision reports from the simulator. */
    data class MeanCollisionAlert(
        val collisions: List<MeanCollisionEntry>,
    ) : Incoming()

    /** HealthMessage (Low 138): simulator-reported avatar health (0..100). */
    data class HealthMessage(
        val health: Float,
    ) : Incoming()

    /** LoadURL (Low 194): an object script's `llLoadURL` web page request. */
    data class LoadURL(
        val objectName: String,
        val objectId: UUID,
        val ownerId: UUID,
        val ownerIsGroup: Boolean,
        val message: String,
        val url: String,
    ) : Incoming()

    /** ScriptTeleportRequest (Low 195): an object script's `llMapDestination` world-map request. */
    data class ScriptTeleportRequest(
        val objectName: String,
        val simName: String,
        val simPosition: FloatArray,
        val lookAt: FloatArray,
    ) : Incoming() {
        override fun equals(other: Any?): Boolean = this === other || (
            other is ScriptTeleportRequest &&
                objectName == other.objectName &&
                simName == other.simName &&
                simPosition.contentEquals(other.simPosition) &&
                lookAt.contentEquals(other.lookAt)
            )

        override fun hashCode(): Int {
            var result = objectName.hashCode()
            result = 31 * result + simName.hashCode()
            result = 31 * result + simPosition.contentHashCode()
            result = 31 * result + lookAt.contentHashCode()
            return result
        }
    }

    /**
     * SimulatorViewerTimeMessage (Low 150): the simulator's space-time counter plus the sun's
     * direction, phase and angular velocity. The official viewer (design §6) keeps only
     * UsecSinceStart — SunPhase (radians, 0 = 06:00 sunrise) and SunDirection are decoded and
     * explicitly ignored; the EEP day cycle comes from wall-clock + day offset instead.
     */
    data class SimulatorViewerTime(
        val usecSinceStart: Long,
        val secPerDay: Long,
        val secPerYear: Long,
        val sunDirection: FloatArray,
        val sunPhase: Float,
        val sunAngVelocity: FloatArray,
    ) : Incoming()

    /**
     * SimStats (Low 140): periodic simulator health metrics (`Region` block + variable `Stat` blocks).
     * Standard `LLStatID` values include `0` (time dilation), `1` (sim FPS), `2` (physics FPS),
     * `13` (agents), and `15` (active scripts).
     */
    data class SimStats(
        val regionX: Long,
        val regionY: Long,
        val regionFlags: Long,
        val objectCapacity: Long,
        val stats: Map<Int, Float>,
    ) : Incoming()
    data class MapBlocks(val blocks: List<MapBlockInfo>) : Incoming()
    data class MapItems(val flags: Long, val itemType: Int, val items: List<MapItemInfo>) : Incoming()
    data class KickUser(val reason: String) : Incoming()
    data object LogoutReply : Incoming()

    /**
     * A GenericStreamingMessage (High 31): an experimental streaming method plus its
     * payload. The only method the viewer handles is 0x4175 (GLTF material override,
     * LLSD Notation); anything else gets a once-only warning at the dispatch site.
     */
    data class GenericStreaming(val method: Int, val data: ByteArray) : Incoming()
    data class DirPlacesReply(val queryId: UUID, val results: List<DirPlaceResult>, val hasMore: Boolean = false) : Incoming()
    data class DirLandReply(val queryId: UUID, val results: List<DirLandResult>, val hasMore: Boolean = false) : Incoming()
    data class DirPeopleReply(val queryId: UUID, val results: List<DirPeopleResult>, val hasMore: Boolean = false) : Incoming()
    data class DirEventsReply(val queryId: UUID, val results: List<DirEventResult>, val hasMore: Boolean = false) : Incoming()
    data class DirGroupsReply(val queryId: UUID, val results: List<DirGroupResult>, val hasMore: Boolean = false) : Incoming()
    data class DirClassifiedReply(val queryId: UUID, val results: List<DirClassifiedResult>, val hasMore: Boolean = false) : Incoming()
    data class ParcelAccessListReply(val localId: Int, val flags: Long, val entries: List<ParcelAccessEntry>) : Incoming()
    data class ParcelObjectOwnersReply(val owners: List<ParcelObjectOwner>) : Incoming()
    data class ForceObjectSelect(val resetList: Boolean, val objectLocalIds: List<Long>) : Incoming()
    data class ParcelDwellReply(val localId: Int, val parcelId: UUID, val dwell: Float) : Incoming()

    /** MuteListUpdate (Low 318): simulator announces a mute list file ready for Xfer download from LL_PATH_CACHE. */
    data class MuteListUpdate(val agentId: UUID, val filename: String) : Incoming()

    /** UseCachedMuteList (Low 319): simulator confirms the viewer's cached MuteCRC is current. */
    data class UseCachedMuteList(val agentId: UUID) : Incoming()

    /** GenericMessage (Low 261): method-dispatched simulator message (e.g. `"emptymutelist"`). */
    data class GenericMessage(
        val agentId: UUID,
        val sessionId: UUID,
        val transactionId: UUID,
        val method: String,
        val invoice: UUID,
        val params: List<String>,
    ) : Incoming()

    /** RequestXfer (Low 156): simulator requesting an outbound Xfer stream (e.g. for a >1000-byte asset upload). */
    data class RequestXfer(
        val xferId: Long,
        val filename: String,
        val filePath: Int,
        val deleteOnCompletion: Boolean,
        val useBigPackets: Boolean,
        val vFileId: UUID,
        val vFileType: Int,
    ) : Incoming()

    /** ConfirmXferPacket (High 19): simulator acknowledging receipt of an outbound Xfer chunk. */
    data class ConfirmXferPacket(val xferId: Long, val packet: Long) : Incoming() {
        val packetNum: Int get() = (packet and 0x0FFFFFFFL).toInt()
    }

    /** SendXferPacket (High 18): one Xfer chunk; bit 0x80000000 on [packet] marks EOF, and packet 0 prefixes a 4-byte S32 total size. */
    data class SendXferPacket(val xferId: Long, val packet: Long, val data: ByteArray) : Incoming() {
        val packetNum: Int get() = (packet and 0x0FFFFFFFL).toInt()
        val isLastPacket: Boolean get() = (packet and 0x80000000L) != 0L
    }

    /** AbortXfer (Low 157): simulator aborted an Xfer transfer. */
    data class AbortXfer(val xferId: Long, val result: Int) : Incoming()

    /** InitiateDownload (Low 403): simulator ready for viewer to Xfer-download a file (e.g. RAW terrain). */
    data class InitiateDownload(
        val agentId: UUID,
        val simFilename: String,
        val viewerFilename: String,
    ) : Incoming()

    /** TransferInfo (Low 154): simulator metadata for a UDP asset transfer (status, size, params). */
    data class TransferInfo(
        val transferId: UUID,
        val channelType: Int,
        val targetType: Int,
        val status: Int,
        val size: Int,
        val params: ByteArray,
    ) : Incoming()

    /** TransferPacket (High 17): one ordered chunk of a UDP asset transfer. */
    data class TransferPacket(
        val transferId: UUID,
        val channelType: Int,
        val packet: Int,
        val status: Int,
        val data: ByteArray,
    ) : Incoming()

    /** TransferAbort (Low 155): abort notification for a UDP asset transfer. */
    data class TransferAbort(
        val transferId: UUID,
        val channelType: Int,
    ) : Incoming()

    /** ImageData (High 9): header + packet 0 payload of a UDP texture transfer. */
    data class ImageData(
        val imageId: UUID,
        val codec: Int,
        val size: Long,
        val packets: Int,
        val data: ByteArray,
    ) : Incoming()

    /** ImagePacket (High 10): subsequent packet (1..packets-1) of a UDP texture transfer. */
    data class ImagePacket(
        val imageId: UUID,
        val packet: Int,
        val data: ByteArray,
    ) : Incoming()

    /** ImageNotInDatabase (Low 86): simulator report that a requested UDP texture UUID does not exist. */
    data class ImageNotInDatabase(val imageId: UUID) : Incoming()
    data class ObjectProperties(val items: List<ObjectInspectInfo>) : Incoming()
    data class GroupProfileReply(val profile: GroupProfile) : Incoming()
    data class PlacesReply(
        val queryId: UUID,
        val transactionId: UUID,
        val parcels: List<GroupParcelInfo>,
        val hasMore: Boolean = false,
    ) : Incoming()
    data class GroupAccountSummaryReply(val summary: GroupAccountSummary) : Incoming()
    data class GroupAccountDetailsReply(val details: GroupAccountDetails) : Incoming()
    data class GroupAccountTransactionsReply(val transactions: GroupAccountTransactions) : Incoming()
    data class GroupNoticesListReply(val groupId: UUID, val notices: List<GroupNoticeSummary>) : Incoming()
    data class JoinGroupReply(val groupId: UUID, val success: Boolean) : Incoming()
    data class LeaveGroupReply(val groupId: UUID, val success: Boolean) : Incoming()
    data class GroupTitlesReply(val groupId: UUID, val requestId: UUID, val titles: List<GroupTitle>) : Incoming()
    data class GroupMembersReply(
        val groupId: UUID,
        val requestId: UUID,
        val totalMemberCount: Int,
        val members: List<GroupMember>,
    ) : Incoming()
    data class GroupRoleDataReply(
        val groupId: UUID,
        val requestId: UUID,
        val totalRoleCount: Int,
        val roles: List<GroupRoleData>,
    ) : Incoming()
    data class GroupRoleMembersReply(
        val groupId: UUID,
        val requestId: UUID,
        val totalPairs: Int,
        val pairs: List<GroupRoleMemberPair>,
    ) : Incoming()
    data class CreateGroupReply(
        val groupId: UUID,
        val success: Boolean,
        val message: String,
    ) : Incoming()
    data class EjectGroupMemberReply(val groupId: UUID, val success: Boolean) : Incoming()
    data class ParcelInfoReply(val info: ParcelDirectoryInfo) : Incoming()
    data class EventInfoReply(val info: EventDirectoryInfo) : Incoming()
    data class ReplyTaskInventory(val taskId: UUID, val serial: Int, val filename: String) : Incoming()
    data class ScriptRunningReply(val objectId: UUID, val itemId: UUID, val running: Boolean, val mono: Boolean) : Incoming()
    data class AvatarNotesReply(val targetId: UUID, val notes: String) : Incoming()
    data class AvatarPicksReply(val targetId: UUID, val picks: List<AvatarPickSummary>) : Incoming()
    data class PickInfoReply(val detail: AvatarPickDetail) : Incoming()
    data class AvatarClassifiedReply(val targetId: UUID, val classifieds: List<AvatarClassifiedSummary>) : Incoming()
    data class ClassifiedInfoReply(val detail: AvatarClassifiedDetail) : Incoming()
    data class EstateCovenantReply(val info: EstateCovenantInfo) : Incoming()
    data class TelehubInfo(
        val objectId: UUID,
        val objectName: String,
        val position: Vec3,
        val rotation: Quat,
        val spawnPoints: List<Vec3>,
    ) : Incoming()
    data class EstateOwnerMessage(
        val agentId: UUID,
        val sessionId: UUID,
        val transactionId: UUID,
        val method: String,
        val invoice: UUID,
        val params: List<String>,
        val reply: EstateOwnerReply,
    ) : Incoming()
    data class LandStatReply(
        val reportType: LandStatReportType,
        val requestFlags: Long,
        val totalObjectCount: Int,
        val entries: List<LandStatEntry>,
    ) : Incoming()
    data class TerminateFriendship(val agentId: UUID, val exFriendId: UUID) : Incoming()

    /** OfferCallingCard (Low 301): incoming calling card offer from another resident. */
    data class OfferCallingCard(
        val sourceId: UUID,
        val destId: UUID,
        val transactionId: UUID,
    ) : Incoming()

    /** AcceptCallingCard (Low 302): recipient accepted an outgoing calling card offer. */
    data class AcceptCallingCard(
        val agentId: UUID,
        val transactionId: UUID,
        val folderIds: List<UUID>,
    ) : Incoming()

    /** DeclineCallingCard (Low 303): recipient declined an outgoing calling card offer. */
    data class DeclineCallingCard(
        val agentId: UUID,
        val transactionId: UUID,
    ) : Incoming()
    data class ChangeUserRights(val agentId: UUID, val rights: List<Pair<UUID, Int>>) : Incoming()

    /** UpdateCreateInventoryItem (Low 267): live simulator inventory item creation or update. */
    data class UpdateCreateInventoryItem(
        val agentId: UUID,
        val simApproved: Boolean,
        val transactionId: UUID,
        val items: List<InventoryItem>,
        val callbackIds: List<Long> = emptyList(),
    ) : Incoming()

    /** BulkUpdateInventory (Low 281): live simulator bulk delivery of folders and/or items. */
    data class BulkUpdateInventory(
        val agentId: UUID,
        val transactionId: UUID,
        val folders: List<InventoryFolder>,
        val items: List<InventoryItem>,
        val callbackIds: List<Long> = emptyList(),
    ) : Incoming()

    /** RemoveInventoryItem (Low 270): simulator notification that inventory items were removed. */
    data class RemoveInventoryItem(
        val agentId: UUID,
        val itemIds: List<UUID>,
    ) : Incoming()

    /** DeRezAck (Low 292): simulator acknowledgement of a `DeRezObject` request. */
    data class DeRezAck(
        val transactionId: UUID,
        val success: Boolean,
    ) : Incoming()

    /** AssetUploadComplete (Low 334): legacy UDP confirmation of an uploaded asset payload. */
    data class AssetUploadComplete(
        val assetId: UUID,
        val assetType: Int,
        val success: Boolean,
    ) : Incoming()

    /** InventoryDescendents (Low 278): UDP reply to FetchInventoryDescendents with folder children. */
    data class InventoryDescendents(
        val folderId: UUID,
        val ownerId: UUID,
        val version: Int,
        val descendents: Int,
        val folders: List<InventoryFolder>,
        val items: List<InventoryItem>,
    ) : Incoming()
    data class Unhandled(val id: Int) : Incoming()
}

data class MapBlockInfo(val x: Int, val y: Int, val name: String, val access: Int, val regionFlags: Long, val waterHeight: Int, val agents: Int, val mapImageId: UUID)

/** Standard Second Life / OpenSimulator `MapItemRequest` / `MapItemReply` item types (`LLMapItemType`). */
object MapItemType {
    const val TELEHUB = 1
    const val PG_EVENT = 2
    const val MATURE_EVENT = 3
    const val POPULAR = 4
    const val INFOHUB = 5
    const val LAND_FOR_SALE_OLD = 6
    const val AGENT_LOCATIONS = 7
    const val LAND_FOR_SALE = 8
    const val CLASSIFIED = 9
    const val ADULT_LAND_FOR_SALE = 10
    const val ADULT_EVENT = 11

    val DEFAULT_SIM_INFO_TYPES: List<Int> = listOf(
        AGENT_LOCATIONS,
        TELEHUB,
        INFOHUB,
        PG_EVENT,
        MATURE_EVENT,
        ADULT_EVENT,
        POPULAR,
        CLASSIFIED,
    )

    /**
     * Resolves the ordered list of `MapItemRequest` item types for the active World Map overlay
     * layers, including [LAND_FOR_SALE] (8) and [ADULT_LAND_FOR_SALE] (10) when land sales are
     * enabled.
     */
    fun activeItemTypesForLayers(
        showPeople: Boolean = true,
        showInfohubs: Boolean = true,
        showLandForSale: Boolean = true,
        showGeneralEvents: Boolean = true,
        showModerateEvents: Boolean = true,
        showAdultEvents: Boolean = false,
    ): List<Int> = buildList {
        if (showPeople) add(AGENT_LOCATIONS)
        if (showInfohubs) {
            add(TELEHUB)
            add(INFOHUB)
        }
        if (showLandForSale) {
            add(LAND_FOR_SALE)
            add(ADULT_LAND_FOR_SALE)
        }
        if (showGeneralEvents) add(PG_EVENT)
        if (showModerateEvents) add(MATURE_EVENT)
        if (showAdultEvents) add(ADULT_EVENT)
    }

    fun label(itemType: Int): String = when (itemType) {
        TELEHUB -> "Telehub"
        PG_EVENT -> "General Event"
        MATURE_EVENT -> "Moderate Event"
        ADULT_EVENT -> "Adult Event"
        POPULAR -> "Popular Place"
        INFOHUB -> "Infohub"
        LAND_FOR_SALE_OLD, LAND_FOR_SALE -> "Land for Sale"
        ADULT_LAND_FOR_SALE -> "Adult Land for Sale"
        AGENT_LOCATIONS -> "Residents"
        CLASSIFIED -> "Classified"
        else -> "Map Item"
    }
}

/** One item returned by `MapItemReply` (Low 411). [globalX] and [globalY] are world coordinates in meters. */
data class MapItemInfo(
    val itemType: Int,
    val globalX: Long,
    val globalY: Long,
    val id: UUID,
    val extra: Int,
    val extra2: Int,
    val name: String,
) {
    val gridX: Int get() = (globalX / 256L).toInt().coerceAtLeast(0)
    val gridY: Int get() = (globalY / 256L).toInt().coerceAtLeast(0)
    val localX: Float get() = (globalX % 256L).toFloat().coerceIn(0f, 255f)
    val localY: Float get() = (globalY % 256L).toFloat().coerceIn(0f, 255f)
    val regionHandle: Long get() = ((gridX.toLong() * 256L) shl 32) or ((gridY.toLong() * 256L) and 0xFFFFFFFFL)
}
