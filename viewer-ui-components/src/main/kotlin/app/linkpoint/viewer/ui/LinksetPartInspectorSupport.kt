package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.ViewerSession
import java.util.UUID
import kotlinx.coroutines.delay

private const val LINKSET_FLAG_SCRIPTED_MASK: Long = 0x00000004L
private const val LINKSET_PARTS_PROPS_BATCH_SIZE: Int = 6
private const val LINKSET_PARTS_PROPS_BATCH_DELAY_MS: Long = 180L

/**
 * Lightweight UI model representing one prim in a multi-prim linkset inside the Object Inspector.
 */
data class LinksetPartInspectorItem(
    val linkIndex: Int,
    val localId: Long,
    val fullId: UUID?,
    val isRoot: Boolean,
    val name: String,
    val description: String,
    val creatorId: UUID?,
    val creatorName: String,
    val ownerId: UUID?,
    val ownerName: String,
    val creationDate: Long,
    val isScripted: Boolean,
    val propertiesLoaded: Boolean,
)

private fun UUID?.takeNonZeroLinksetUuid(): UUID? = this?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }

/**
 * Maps deterministic root-first [members] (from `SceneStore.linksetMembers`) into
 * [LinksetPartInspectorItem] rows enriched with cached `ObjectProperties` and resolved names.
 */
fun buildLinksetPartInspectorItems(
    members: List<SimObject>,
    propsMap: Map<UUID, ObjectPropertiesInfo>,
    propsLookup: (Long, UUID?) -> ObjectPropertiesInfo?,
    knownNames: Map<UUID, String>,
    knownGroupNames: Map<UUID, String> = emptyMap(),
    unnamedLabel: String,
): List<LinksetPartInspectorItem> = members.mapIndexed { index, member ->
    val fullId = member.fullId.takeNonZeroLinksetUuid()
    val partProps = fullId?.let { propsMap[it] } ?: propsLookup(member.localId, fullId)
    val name =
        partProps?.name?.takeIf { it.isNotBlank() }
            ?: fullId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
            ?: member.text?.takeIf { it.isNotBlank() }
            ?: unnamedLabel
    val description = partProps?.description?.takeIf { it.isNotBlank() } ?: ""
    val creatorId = partProps?.creatorId.takeNonZeroLinksetUuid()
    val creatorName = creatorId?.let { id -> knownNames[id]?.takeIf { it.isNotBlank() } } ?: "—"
    val ownerId = (partProps?.ownerId ?: member.ownerId).takeNonZeroLinksetUuid()
    val groupId = partProps?.groupId.takeNonZeroLinksetUuid()
    val ownerName =
        when {
            ownerId != null -> knownNames[ownerId]?.takeIf { it.isNotBlank() } ?: "—"
            groupId != null -> knownGroupNames[groupId]?.takeIf { it.isNotBlank() } ?: "—"
            else -> "—"
        }
    LinksetPartInspectorItem(
        linkIndex = index + 1,
        localId = member.localId,
        fullId = fullId,
        isRoot = index == 0,
        name = name,
        description = description,
        creatorId = creatorId,
        creatorName = creatorName,
        ownerId = ownerId,
        ownerName = ownerName,
        creationDate = partProps?.creationDate ?: 0L,
        isScripted = (member.updateFlags and LINKSET_FLAG_SCRIPTED_MASK) != 0L,
        propertiesLoaded = partProps != null,
    )
}

/** Reject a delayed batch's stale local-ID mapping before selecting the simulator object. */
fun currentLinksetPartRequestIdentity(
    part: LinksetPartInspectorItem,
    currentFullId: UUID?,
): Pair<Long, UUID>? {
    val expected = part.fullId ?: return null
    if (expected != currentFullId || expected == UUID(0L, 0L)) return null
    return part.localId to expected
}

@Composable
fun rememberLinksetPartsPropertyLoader(
    session: ViewerSession,
    isConnected: Boolean,
    objectKey: Any,
): suspend (List<LinksetPartInspectorItem>) -> Unit {
    val requestedParts = remember(session, isConnected, objectKey) { mutableSetOf<Pair<Long, UUID>>() }
    val requestedAgentIds = remember(session, isConnected, objectKey) { mutableSetOf<UUID>() }
    return remember(session, isConnected, objectKey) {
        { parts ->
            if (isConnected) {
                val pending = parts.filter { part ->
                    val identity = currentLinksetPartRequestIdentity(part, session.scene.get(part.localId)?.fullId)
                    (!part.propertiesLoaded || part.creationDate == 0L) && identity != null && identity !in requestedParts
                }
                val batches = pending.chunked(LINKSET_PARTS_PROPS_BATCH_SIZE)
                for ((batchIndex, batch) in batches.withIndex()) {
                    for (part in batch) {
                        // A child can disappear or recycle its local ID during the inter-batch delay.
                        val identity = currentLinksetPartRequestIdentity(part, session.scene.get(part.localId)?.fullId)
                            ?: continue
                        if (identity in requestedParts) continue
                        val sent = runConnectedSessionAction(session) {
                            session.requestObjectProperties(identity.first, identity.second, force = true)
                        }
                        if (sent) {
                            val _ = requestedParts.add(identity)
                        }
                    }
                    if (batchIndex < batches.lastIndex) {
                        delay(LINKSET_PARTS_PROPS_BATCH_DELAY_MS)
                    }
                }
                for (part in parts) {
                    if (currentLinksetPartRequestIdentity(part, session.scene.get(part.localId)?.fullId) == null) continue
                    val cid = part.creatorId
                    if (cid != null && part.creatorName == "—" && requestedAgentIds.add(cid)) {
                        val _ = runConnectedSessionAction(session) {
                            session.requestAgentName(cid)
                        }
                    }
                    val oid = part.ownerId
                    if (oid != null && part.ownerName == "—" && requestedAgentIds.add(oid)) {
                        val _ = runConnectedSessionAction(session) {
                            session.requestAgentName(oid)
                        }
                    }
                }
            }
        }
    }
}
