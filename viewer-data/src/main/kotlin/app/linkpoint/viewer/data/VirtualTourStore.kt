package app.linkpoint.viewer.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** Semantic kind of interactive hotspot anchored to spherical `(yawDeg, pitchDeg)` coordinates. */
@Serializable
enum class VirtualTourHotspotType {
    /** Directional portal transitioning to [VirtualTourHotspot.targetSceneId]. */
    PORTAL,

    /** Floating informational annotation pin. */
    INFO,

    /** Teleport pin pointing to the scene's Second Life SLURL (omitted when location is hidden). */
    SLURL,
}

/**
 * Interactive hotspot placed on a 360° equirectangular sphere inside a [VirtualTourScene].
 */
@Serializable
data class VirtualTourHotspot(
    val id: String,
    val type: VirtualTourHotspotType = VirtualTourHotspotType.PORTAL,
    val yawDeg: Float = 0f,
    val pitchDeg: Float = 0f,
    val label: String = "",
    val targetSceneId: String? = null,
    val note: String = "",
) {
    fun sanitized(): VirtualTourHotspot {
        val cleanId = id.trim().ifEmpty { UUID.randomUUID().toString() }
        val cleanYaw = if (yawDeg.isFinite()) normalizeYaw(yawDeg) else 0f
        val cleanPitch = if (pitchDeg.isFinite()) pitchDeg.coerceIn(-85f, 85f) else 0f
        val cleanLabel = label.trim().take(MAX_LABEL_LENGTH)
        val cleanNote = note.trim().take(MAX_NOTE_LENGTH)
        val cleanTarget = targetSceneId?.trim()?.takeIf { it.isNotEmpty() }
        return copy(
            id = cleanId,
            yawDeg = cleanYaw,
            pitchDeg = cleanPitch,
            label = cleanLabel,
            targetSceneId = if (type == VirtualTourHotspotType.PORTAL) cleanTarget else null,
            note = cleanNote,
        )
    }

    companion object {
        const val MAX_LABEL_LENGTH = 80
        const val MAX_NOTE_LENGTH = 400

        internal fun normalizeYaw(yawDeg: Float): Float {
            var y = yawDeg % 360f
            if (y < 0f) y += 360f
            return if (y >= 360f) 0f else y
        }
    }
}

/**
 * Ordered scene reference inside a [VirtualTour], keyed by [SnapshotJournalEntry.id].
 */
@Serializable
data class VirtualTourScene(
    val id: String,
    val journalEntryId: String,
    val title: String = "",
    val initialYawDeg: Float = 0f,
    val initialPitchDeg: Float = 0f,
    val hotspots: List<VirtualTourHotspot> = emptyList(),
) {
    fun sanitized(): VirtualTourScene {
        val cleanId = id.trim().ifEmpty { UUID.randomUUID().toString() }
        val cleanEntryId = journalEntryId.trim()
        val cleanTitle = title.trim().take(MAX_TITLE_LENGTH)
        val cleanYaw = if (initialYawDeg.isFinite()) VirtualTourHotspot.normalizeYaw(initialYawDeg) else 0f
        val cleanPitch = if (initialPitchDeg.isFinite()) initialPitchDeg.coerceIn(-85f, 85f) else 0f
        val seenHotspots = HashSet<String>()
        val cleanHotspots = hotspots.asSequence()
            .map { it.sanitized() }
            .filter { seenHotspots.add(it.id) }
            .take(MAX_HOTSPOTS_PER_SCENE)
            .toList()
        return copy(
            id = cleanId,
            journalEntryId = cleanEntryId,
            title = cleanTitle,
            initialYawDeg = cleanYaw,
            initialPitchDeg = cleanPitch,
            hotspots = cleanHotspots,
        )
    }

    companion object {
        const val MAX_TITLE_LENGTH = 80
        const val MAX_HOTSPOTS_PER_SCENE = 32
    }
}

/**
 * Named multi-scene 360° virtual tour persisted locally per account.
 */
@Serializable
data class VirtualTour(
    val id: String,
    val title: String,
    val scenes: List<VirtualTourScene> = emptyList(),
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val updatedAtEpochMs: Long = createdAtEpochMs,
) {
    fun sanitized(): VirtualTour {
        val cleanId = id.trim().ifEmpty { UUID.randomUUID().toString() }
        val cleanTitle = title.trim().ifEmpty { DEFAULT_TOUR_TITLE }.take(MAX_TITLE_LENGTH)
        val seenScenes = HashSet<String>()
        val cleanScenes = scenes.asSequence()
            .map { it.sanitized() }
            .filter { it.journalEntryId.isNotEmpty() && seenScenes.add(it.id) }
            .take(MAX_SCENES_PER_TOUR)
            .toList()
        val validSceneIds = cleanScenes.mapTo(HashSet()) { it.id }
        val prunedScenes = cleanScenes.map { scene ->
            scene.copy(
                hotspots = scene.hotspots.map { hotspot ->
                    if (
                        hotspot.type == VirtualTourHotspotType.PORTAL &&
                        hotspot.targetSceneId != null &&
                        hotspot.targetSceneId !in validSceneIds
                    ) {
                        hotspot.copy(targetSceneId = null)
                    } else {
                        hotspot
                    }
                },
            )
        }
        val created = createdAtEpochMs.coerceAtLeast(0L)
        val updated = updatedAtEpochMs.coerceAtLeast(created)
        return copy(
            id = cleanId,
            title = cleanTitle,
            scenes = prunedScenes,
            createdAtEpochMs = created,
            updatedAtEpochMs = updated,
        )
    }

    companion object {
        const val DEFAULT_TOUR_TITLE = "360° Virtual Tour"
        const val MAX_TITLE_LENGTH = 100
        const val MAX_SCENES_PER_TOUR = 32
    }
}

/**
 * Runtime join of a [VirtualTourScene] with its underlying [SnapshotJournalEntry], surfacing
 * [isMissing] when the journal entry was deleted or its content URI is no longer resolvable.
 */
data class ResolvedVirtualTourScene(
    val scene: VirtualTourScene,
    val journalEntry: SnapshotJournalEntry?,
    val isMissing: Boolean,
) {
    val displayTitle: String
        get() = scene.title.ifBlank {
            journalEntry?.parcelName?.takeIf { it.isNotBlank() }
                ?: journalEntry?.regionName?.takeIf { it.isNotBlank() }
                ?: journalEntry?.fileName?.takeIf { it.isNotBlank() }
                ?: "Scene"
        }

    val coordinatesLabel: String?
        get() {
            val e = journalEntry ?: return null
            if (!e.hasTeleportLocation) return null
            val region = e.regionName?.takeIf { it.isNotBlank() } ?: return null
            val x = e.x
            val y = e.y
            val z = e.z
            return if (x != null && y != null && z != null) {
                "$region ($x, $y, $z)"
            } else {
                region
            }
        }

    val slurl: String?
        get() = journalEntry?.takeIf { it.hasTeleportLocation }?.slurl
}

@Serializable
private data class VirtualTourDocument(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val tours: List<VirtualTour> = emptyList(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

/**
 * Dependency-free JSON codec for [VirtualTour] lists backed by `kotlinx.serialization.json`.
 */
object VirtualTourCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    fun encode(tours: List<VirtualTour>): String {
        val sanitized = tours.map { it.sanitized() }
        return json.encodeToString(
            VirtualTourDocument.serializer(),
            VirtualTourDocument(tours = sanitized),
        )
    }

    fun decode(raw: String?): List<VirtualTour> {
        if (raw.isNullOrBlank()) return emptyList()
        val parsed = runCatching {
            json.decodeFromString(VirtualTourDocument.serializer(), raw)
        }.getOrNull() ?: return emptyList()
        val seen = HashSet<String>()
        return parsed.tours.asSequence()
            .map { it.sanitized() }
            .filter { seen.add(it.id) }
            .sortedByDescending { it.updatedAtEpochMs }
            .toList()
    }
}

/**
 * Per-account persistent local store for multi-scene 360° [VirtualTour] graphs.
 *
 * Disk layout: `<rootDir>/<sanitizedAccountScope>/virtual_tours.json` written atomically via
 * [FlatAccountJsonStore].
 */
class VirtualTourStore(
    rootDir: File,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    maxToursPerAccount: Int = DEFAULT_MAX_TOURS_PER_ACCOUNT,
) {
    private val lock = Any()
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    @Volatile
    private var effectiveMaxToursPerAccount: Int = maxToursPerAccount.coerceAtLeast(1)

    private val store = FlatAccountJsonStore<List<VirtualTour>>(
        rootDir = rootDir,
        fileName = DATA_FILE_NAME,
        maxTotalBytes = maxTotalBytes,
        defaultValue = { emptyList() },
        encode = VirtualTourCodec::encode,
        decode = VirtualTourCodec::decode,
    )

    fun loadTours(accountScope: String): List<VirtualTour> {
        if (accountScope.isBlank()) return emptyList()
        return synchronized(lock) {
            store.load(accountScope)
        }
    }

    fun findTour(accountScope: String, tourId: String): VirtualTour? {
        if (accountScope.isBlank() || tourId.isBlank()) return null
        return loadTours(accountScope).firstOrNull { it.id == tourId }
    }

    fun upsertTour(accountScope: String, tour: VirtualTour): VirtualTour? {
        if (accountScope.isBlank()) return null
        val sanitized = tour.sanitized()
        val saved = synchronized(lock) {
            val current = store.load(accountScope)
            val updated = (listOf(sanitized) + current.filterNot { it.id == sanitized.id })
                .sortedByDescending { it.updatedAtEpochMs }
                .take(effectiveMaxToursPerAccount)
            store.save(accountScope, updated)
        }
        if (saved) {
            _revision.value += 1L
            return sanitized
        }
        return null
    }

    fun deleteTour(accountScope: String, tourId: String): Boolean {
        if (accountScope.isBlank() || tourId.isBlank()) return false
        val removed = synchronized(lock) {
            val current = store.load(accountScope)
            val next = current.filterNot { it.id == tourId }
            if (next.size == current.size) return@synchronized false
            store.save(accountScope, next)
        }
        if (removed) {
            _revision.value += 1L
        }
        return removed
    }

    fun clearAccount(accountScope: String): Boolean {
        val cleared = synchronized(lock) { store.clearAccount(accountScope) }
        if (cleared) {
            _revision.value += 1L
        }
        return cleared
    }

    fun clearGrid(gridCacheKey: String): Int {
        val deleted = synchronized(lock) { store.clearGrid(gridCacheKey) }
        if (deleted > 0) {
            _revision.value += 1L
        }
        return deleted
    }

    fun clearAllGrids(): Int {
        val deleted = synchronized(lock) { store.clearAllGrids() }
        if (deleted > 0) {
            _revision.value += 1L
        }
        return deleted
    }

    companion object {
        const val DIRECTORY_NAME = "virtual_tours"
        const val DATA_FILE_NAME = "virtual_tours.json"
        const val DEFAULT_MAX_TOTAL_BYTES = 4L * 1024L * 1024L
        const val DEFAULT_MAX_TOURS_PER_ACCOUNT = 64

        /**
         * Resolves each [VirtualTourScene] against [journalEntries] and [isUriResolvable].
         * Any scene whose journal entry was deleted or whose content URI cannot be resolved
         * is returned with [ResolvedVirtualTourScene.isMissing] = `true` so callers can display
         * a missing-scene placeholder instead of crashing.
         */
        fun resolveScenes(
            tour: VirtualTour,
            journalEntries: List<SnapshotJournalEntry>,
            isUriResolvable: (String) -> Boolean = { true },
        ): List<ResolvedVirtualTourScene> {
            val byId = journalEntries.associateBy { it.id.toString() }
            return tour.scenes.map { scene ->
                val entry = byId[scene.journalEntryId]
                val resolvable = entry != null && entry.contentUri.isNotBlank() && isUriResolvable(entry.contentUri)
                ResolvedVirtualTourScene(
                    scene = scene,
                    journalEntry = entry,
                    isMissing = !resolvable,
                )
            }
        }
    }
}
