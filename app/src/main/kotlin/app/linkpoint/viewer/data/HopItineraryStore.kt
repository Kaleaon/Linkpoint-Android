package app.linkpoint.viewer.data

import android.content.Context
import app.linkpoint.core.tools.DecodedHopTour
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopStopStatus
import app.linkpoint.core.tools.HopTourShareCodec
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** Persisted snapshot of all hop itineraries and active tour progress for one account+grid scope. */
data class HopItinerarySnapshot(
    val itineraries: List<HopItinerary> = emptyList(),
    val activeItineraryId: String? = null,
    val activePaused: Boolean = false,
)

/**
 * Pure state-transition reducer for [HopItinerarySnapshot], used by [HopItineraryStore] and
 * [app.linkpoint.viewer.HopItineraryController].
 */
object HopItineraryReducer {
    const val MAX_ITINERARIES: Int = 50
    const val MAX_STOPS_PER_ITINERARY: Int = 64

    fun createItinerary(
        snapshot: HopItinerarySnapshot,
        name: String,
        nowMs: Long,
        id: String = UUID.randomUUID().toString(),
    ): Pair<HopItinerarySnapshot, HopItinerary> {
        val cleanName = name.trim().ifEmpty { "Hop Tour" }
        val created = HopItinerary(
            id = id,
            name = cleanName,
            stops = emptyList(),
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
        )
        val updated = (listOf(created) + snapshot.itineraries).take(MAX_ITINERARIES)
        return snapshot.copy(itineraries = updated) to created
    }

    fun renameItinerary(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        newName: String,
        nowMs: Long,
    ): HopItinerarySnapshot {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) return snapshot
        return snapshot.copy(
            itineraries = snapshot.itineraries.map { item ->
                if (item.id == itineraryId) {
                    item.copy(name = cleanName, updatedAtMs = nowMs)
                } else {
                    item
                }
            },
        )
    }

    fun moveItinerary(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        delta: Int,
    ): HopItinerarySnapshot {
        val idx = snapshot.itineraries.indexOfFirst { it.id == itineraryId }
        if (idx < 0) return snapshot
        val target = (idx + delta).coerceIn(0, snapshot.itineraries.lastIndex)
        if (target == idx) return snapshot
        val mutable = snapshot.itineraries.toMutableList()
        val moved = mutable.removeAt(idx)
        mutable.add(target, moved)
        return snapshot.copy(itineraries = mutable)
    }

    fun duplicateItinerary(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        copySuffix: String,
        nowMs: Long,
    ): Pair<HopItinerarySnapshot, HopItinerary?> {
        val source = snapshot.itineraries.firstOrNull { it.id == itineraryId } ?: return snapshot to null
        val duplicated = source.copy(
            id = UUID.randomUUID().toString(),
            name = "${source.name} $copySuffix".trim(),
            stops = source.stops.map { stop ->
                stop.copy(
                    id = UUID.randomUUID().toString(),
                    status = HopStopStatus.PENDING,
                    visitedAtMs = null,
                )
            },
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
        )
        val idx = snapshot.itineraries.indexOfFirst { it.id == itineraryId }
        val mutable = snapshot.itineraries.toMutableList()
        mutable.add((idx + 1).coerceAtMost(mutable.size), duplicated)
        return snapshot.copy(itineraries = mutable.take(MAX_ITINERARIES)) to duplicated
    }

    fun deleteItinerary(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
    ): HopItinerarySnapshot {
        val remaining = snapshot.itineraries.filterNot { it.id == itineraryId }
        val clearedActive = if (snapshot.activeItineraryId == itineraryId) null else snapshot.activeItineraryId
        return snapshot.copy(
            itineraries = remaining,
            activeItineraryId = clearedActive,
            activePaused = if (clearedActive == null) false else snapshot.activePaused,
        )
    }

    fun addStop(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        stop: HopItineraryStop,
        nowMs: Long,
    ): HopItinerarySnapshot = snapshot.copy(
        itineraries = snapshot.itineraries.map { item ->
            if (item.id == itineraryId) {
                val nextStops = (item.stops + stop).take(MAX_STOPS_PER_ITINERARY)
                item.copy(stops = nextStops, updatedAtMs = nowMs)
            } else {
                item
            }
        },
    )

    fun removeStop(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        stopId: String,
        nowMs: Long,
    ): HopItinerarySnapshot = snapshot.copy(
        itineraries = snapshot.itineraries.map { item ->
            if (item.id == itineraryId) {
                item.copy(
                    stops = item.stops.filterNot { it.id == stopId },
                    updatedAtMs = nowMs,
                )
            } else {
                item
            }
        },
    )

    fun moveStop(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        stopId: String,
        delta: Int,
        nowMs: Long,
    ): HopItinerarySnapshot {
        return snapshot.copy(
            itineraries = snapshot.itineraries.map { item ->
                if (item.id != itineraryId) return@map item
                val idx = item.stops.indexOfFirst { it.id == stopId }
                if (idx < 0) return@map item
                val target = (idx + delta).coerceIn(0, item.stops.lastIndex)
                if (target == idx) return@map item
                val mutable = item.stops.toMutableList()
                val moved = mutable.removeAt(idx)
                mutable.add(target, moved)
                item.copy(stops = mutable, updatedAtMs = nowMs)
            },
        )
    }

    fun toggleStopVisited(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        stopId: String,
        nowMs: Long,
    ): HopItinerarySnapshot {
        return snapshot.copy(
            itineraries = snapshot.itineraries.map { item ->
                if (item.id != itineraryId) return@map item
                item.copy(
                    stops = item.stops.map { stop ->
                        if (stop.id != stopId) {
                            stop
                        } else if (stop.status == HopStopStatus.VISITED) {
                            stop.copy(status = HopStopStatus.PENDING, visitedAtMs = null)
                        } else {
                            stop.copy(status = HopStopStatus.VISITED, visitedAtMs = nowMs)
                        }
                    },
                    updatedAtMs = nowMs,
                )
            },
        )
    }

    /**
     * Marks a stop in [itineraryId] as [HopStopStatus.VISITED] when a teleport completes in
     * [arrivedRegionName], preferring [preferredStopId] when it matches the arrived region (or when
     * [arrivedRegionName] is unavailable).
     */
    fun markArrivalVisited(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        arrivedRegionName: String?,
        preferredStopId: String?,
        nowMs: Long,
    ): Pair<HopItinerarySnapshot, HopItineraryStop?> {
        val itinerary = snapshot.itineraries.firstOrNull { it.id == itineraryId } ?: return snapshot to null
        val normalizedRegion = arrivedRegionName?.trim().orEmpty()
        val matchedStop =
            itinerary.stops.firstOrNull { stop ->
                stop.id == preferredStopId &&
                    stop.status != HopStopStatus.VISITED &&
                    (normalizedRegion.isEmpty() || stop.regionName.equals(normalizedRegion, ignoreCase = true))
            } ?: if (normalizedRegion.isNotEmpty()) {
                itinerary.stops.firstOrNull { stop ->
                    stop.status != HopStopStatus.VISITED &&
                        stop.regionName.equals(normalizedRegion, ignoreCase = true)
                }
            } else {
                null
            }
        if (matchedStop == null) return snapshot to null

        val updatedStop = matchedStop.copy(status = HopStopStatus.VISITED, visitedAtMs = nowMs)
        val updatedSnapshot = snapshot.copy(
            itineraries = snapshot.itineraries.map { item ->
                if (item.id != itineraryId) {
                    item
                } else {
                    item.copy(
                        stops = item.stops.map { if (it.id == matchedStop.id) updatedStop else it },
                        updatedAtMs = nowMs,
                    )
                }
            },
        )
        return updatedSnapshot to updatedStop
    }

    /**
     * Marks [stopId] as [HopStopStatus.DEFERRED] and returns the updated snapshot along with the
     * next open ([HopStopStatus.PENDING]) stop to teleport to immediately, if one exists.
     */
    fun deferStopAndSelectNextOpen(
        snapshot: HopItinerarySnapshot,
        itineraryId: String,
        stopId: String,
        nowMs: Long,
    ): Pair<HopItinerarySnapshot, HopItineraryStop?> {
        val itinerary = snapshot.itineraries.firstOrNull { it.id == itineraryId } ?: return snapshot to null
        if (itinerary.stops.none { it.id == stopId }) return snapshot to null

        val updatedStops = itinerary.stops.map { stop ->
            if (stop.id == stopId) {
                stop.copy(status = HopStopStatus.DEFERRED, visitedAtMs = null)
            } else {
                stop
            }
        }
        val nextOpen = updatedStops.firstOrNull { it.status == HopStopStatus.PENDING && it.id != stopId }
        val updatedSnapshot = snapshot.copy(
            itineraries = snapshot.itineraries.map { item ->
                if (item.id == itineraryId) {
                    item.copy(stops = updatedStops, updatedAtMs = nowMs)
                } else {
                    item
                }
            },
        )
        return updatedSnapshot to nextOpen
    }

    fun importTour(
        snapshot: HopItinerarySnapshot,
        decoded: DecodedHopTour,
        nowMs: Long,
    ): Pair<HopItinerarySnapshot, HopItinerary> {
        val imported = HopItinerary(
            id = UUID.randomUUID().toString(),
            name = decoded.name.trim().ifEmpty { HopTourShareCodec.DEFAULT_TOUR_NAME },
            stops = decoded.stops.take(MAX_STOPS_PER_ITINERARY).map { stop ->
                stop.copy(
                    id = UUID.randomUUID().toString(),
                    status = HopStopStatus.PENDING,
                    visitedAtMs = null,
                )
            },
            createdAtMs = nowMs,
            updatedAtMs = nowMs,
        )
        val updated = (listOf(imported) + snapshot.itineraries).take(MAX_ITINERARIES)
        return snapshot.copy(itineraries = updated) to imported
    }
}

/**
 * File-backed JSON persistence store for multi-stop hop itineraries scoped by canonical
 * account + grid key.
 */
class HopItineraryStore(
    private val storageDir: File,
) {
    constructor(context: Context) : this(File(context.filesDir, DIRECTORY_NAME))

    private val lock = Any()

    fun load(accountScope: String): HopItinerarySnapshot = synchronized(lock) {
        val file = fileForScope(accountScope)
        if (!file.isFile) return HopItinerarySnapshot()
        val raw = runCatching { file.readText() }.getOrNull() ?: return HopItinerarySnapshot()
        return decode(raw) ?: HopItinerarySnapshot()
    }

    fun save(accountScope: String, snapshot: HopItinerarySnapshot) = synchronized(lock) {
        if (!storageDir.exists()) {
            val _ = storageDir.mkdirs()
        }
        val target = fileForScope(accountScope)
        val tmp = File(storageDir, "${target.name}.tmp")
        val encoded = encode(snapshot)
        val _ = runCatching {
            tmp.writeText(encoded)
            if (!tmp.renameTo(target)) {
                target.writeText(encoded)
                val _ = tmp.delete()
            }
        }
    }

    private fun fileForScope(accountScope: String): File {
        val normalized = accountScope.trim().lowercase().ifEmpty { "default" }
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray())
        val hex = digest.joinToString("") { "%02x".format(it) }.take(24)
        return File(storageDir, "itineraries_$hex.json")
    }

    @Serializable
    private data class StopDto(
        val id: String,
        val title: String,
        val regionName: String,
        val x: Int = 128,
        val y: Int = 128,
        val z: Int = 30,
        val slurl: String = "",
        val gridScope: String = "",
        val landmarkAssetId: String? = null,
        val status: String = HopStopStatus.PENDING.name,
        val visitedAtMs: Long? = null,
    )

    @Serializable
    private data class ItineraryDto(
        val id: String,
        val name: String,
        val stops: List<StopDto> = emptyList(),
        val createdAtMs: Long = 0L,
        val updatedAtMs: Long = 0L,
    )

    @Serializable
    private data class SnapshotDto(
        val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
        val itineraries: List<ItineraryDto> = emptyList(),
        val activeItineraryId: String? = null,
        val activePaused: Boolean = false,
    )

    companion object {
        private const val DIRECTORY_NAME = "hop_itineraries"
        const val CURRENT_SCHEMA_VERSION: Int = 1

        @OptIn(ExperimentalSerializationApi::class)
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
            prettyPrint = true
        }

        internal fun encode(snapshot: HopItinerarySnapshot): String {
            val dto = SnapshotDto(
                schemaVersion = CURRENT_SCHEMA_VERSION,
                itineraries = snapshot.itineraries.map { item ->
                    ItineraryDto(
                        id = item.id,
                        name = item.name,
                        stops = item.stops.map { stop ->
                            StopDto(
                                id = stop.id,
                                title = stop.title,
                                regionName = stop.regionName,
                                x = stop.x,
                                y = stop.y,
                                z = stop.z,
                                slurl = stop.slurl,
                                gridScope = stop.gridScope,
                                landmarkAssetId = stop.landmarkAssetId,
                                status = stop.status.name,
                                visitedAtMs = stop.visitedAtMs,
                            )
                        },
                        createdAtMs = item.createdAtMs,
                        updatedAtMs = item.updatedAtMs,
                    )
                },
                activeItineraryId = snapshot.activeItineraryId,
                activePaused = snapshot.activePaused,
            )
            return json.encodeToString(SnapshotDto.serializer(), dto)
        }

        internal fun decode(raw: String): HopItinerarySnapshot? {
            val dto = runCatching { json.decodeFromString(SnapshotDto.serializer(), raw) }.getOrNull()
                ?: return null
            if (dto.schemaVersion != CURRENT_SCHEMA_VERSION) return null
            val itineraries = dto.itineraries.map { item ->
                HopItinerary(
                    id = item.id.ifBlank { UUID.randomUUID().toString() },
                    name = item.name.trim().ifEmpty { "Hop Tour" },
                    stops = item.stops.map { stop ->
                        val parsedStatus = runCatching { HopStopStatus.valueOf(stop.status) }
                            .getOrDefault(HopStopStatus.PENDING)
                        HopItineraryStop(
                            id = stop.id.ifBlank { UUID.randomUUID().toString() },
                            title = stop.title.trim().ifEmpty { stop.regionName },
                            regionName = stop.regionName.trim(),
                            x = stop.x,
                            y = stop.y,
                            z = stop.z,
                            slurl = stop.slurl.ifBlank {
                                HopTourShareCodec.canonicalSlurl(stop.regionName, stop.x, stop.y, stop.z)
                            },
                            gridScope = stop.gridScope,
                            landmarkAssetId = stop.landmarkAssetId,
                            status = parsedStatus,
                            visitedAtMs = stop.visitedAtMs,
                        )
                    },
                    createdAtMs = item.createdAtMs,
                    updatedAtMs = item.updatedAtMs,
                )
            }
            val validActiveId = dto.activeItineraryId?.takeIf { id -> itineraries.any { it.id == id } }
            return HopItinerarySnapshot(
                itineraries = itineraries,
                activeItineraryId = validActiveId,
                activePaused = validActiveId != null && dto.activePaused,
            )
        }
    }
}
