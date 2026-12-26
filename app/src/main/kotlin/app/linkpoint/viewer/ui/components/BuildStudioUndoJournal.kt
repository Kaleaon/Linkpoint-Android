package app.linkpoint.viewer.ui.components

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.login.Grid
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.StudioJournalEntry
import app.linkpoint.core.sim.StudioProjectStore
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.BuildEditKind
import app.linkpoint.viewer.ui.BuildFeaturesSnapshot
import app.linkpoint.viewer.ui.BuildLegacyMaterialSnapshot
import app.linkpoint.viewer.ui.BuildObjectFlagsSnapshot
import app.linkpoint.viewer.ui.BuildObjectSnapshot
import app.linkpoint.viewer.ui.BuildPbrMaterialSnapshot
import app.linkpoint.viewer.ui.BuildSaleSnapshot
import app.linkpoint.viewer.ui.BuildTextureSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Persists [EditHistoryStack] edit transitions from `BuildStudioSheet` into [StudioProjectStore]'s
 * companion JSON Lines undo journal (`journal.jsonl`) after each debounced edit, and rehydrates
 * per-object undo stacks on relaunch / crash recovery.
 */
internal class BuildStudioUndoJournal(
    private val store: StudioProjectStore,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    val maxTrackedObjects: Int = DeviceTierDefaults.STANDARD_BUILD_STUDIO_MAX_TRACKED_UNDO_OBJECTS,
) {
    init {
        require(maxTrackedObjects >= 1) { "maxTrackedObjects must be >= 1, was $maxTrackedObjects" }
    }

    private val sequenceCounter = AtomicLong(0L)
    private val pendingJobs = ConcurrentHashMap<Long, Job>()
    private val pendingBefore = ConcurrentHashMap<Long, BuildObjectSnapshot>()

    /** Current monotonic sequence counter value (hydrated asynchronously via [hydrate]). */
    internal fun currentSequence(): Long = sequenceCounter.get()

    /**
     * Debounces rapid edits for [localId] and flushes the coalesced `(before -> after)` transition
     * to `journal.jsonl` off the main thread.
     */
    fun enqueueTransition(
        scope: CoroutineScope,
        localId: Long,
        before: BuildObjectSnapshot,
        after: BuildObjectSnapshot,
    ) {
        if (before == after) return
        val _ = pendingBefore.putIfAbsent(localId, before)
        pendingJobs[localId]?.cancel()
        pendingJobs[localId] = scope.launch {
            if (debounceMs > 0L) {
                delay(debounceMs)
            }
            val coalescedBefore = pendingBefore.remove(localId) ?: before
            val _ = pendingJobs.remove(localId)
            try {
                withContext(ioDispatcher) {
                    appendTransition(localId, coalescedBefore, after)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort disk journaling must never crash live editing.
            }
        }
    }

    /** Synchronously serializes and appends one transition to `journal.jsonl`. */
    fun appendTransition(
        localId: Long,
        before: BuildObjectSnapshot,
        after: BuildObjectSnapshot,
    ) {
        if (before == after) return
        val seq = sequenceCounter.incrementAndGet()
        store.appendJournalEntry(
            StudioJournalEntry(
                sequence = seq,
                localId = localId,
                editKind = after.kind.name,
                beforeJson = encodeSnapshot(before),
                afterJson = encodeSnapshot(after),
            ),
        )
    }

    /**
     * Hydrates both [sequenceCounter] and per-object [EditHistoryStack] instances in a single
     * [ioDispatcher] pass, keeping at most [maxTrackedObjects] most-recently-edited objects.
     */
    suspend fun hydrate(
        maxCapacity: Int = EditHistoryStack.DEFAULT_CAPACITY,
    ): LinkedHashMap<Long, EditHistoryStack<BuildObjectSnapshot>> = withContext(ioDispatcher) {
        restoreAllHistories(maxCapacity = maxCapacity)
    }

    /**
     * Replays all valid `journal.jsonl` entries in a single pass, updating [sequenceCounter] and
     * returning up to [maxTrackedObjects] most-recently-edited per-object [EditHistoryStack]s.
     */
    fun restoreAllHistories(
        maxCapacity: Int = EditHistoryStack.DEFAULT_CAPACITY,
    ): LinkedHashMap<Long, EditHistoryStack<BuildObjectSnapshot>> {
        val restored = LinkedHashMap<Long, EditHistoryStack<BuildObjectSnapshot>>(16, 0.75f, true)
        val readResult = runCatching { store.readJournal() }.getOrNull() ?: return restored
        var maxSeq = 0L
        for (entry in readResult.entries) {
            if (entry.sequence > maxSeq) {
                maxSeq = entry.sequence
            }
            val before = decodeSnapshot(entry.beforeJson) ?: continue
            val after = decodeSnapshot(entry.afterJson) ?: continue
            val stack = restored.getOrPut(entry.localId) { EditHistoryStack(maxCapacity = maxCapacity) }
            stack.recordTransition(before, after)
            while (restored.size > maxTrackedObjects) {
                val eldestKey = restored.keys.firstOrNull() ?: break
                val _ = restored.remove(eldestKey)
            }
        }
        val _ = sequenceCounter.updateAndGet { current -> maxOf(current, maxSeq) }
        return restored
    }

    /** Replays all valid `journal.jsonl` entries for [localId] into [stack]. */
    fun restoreHistoryForObject(
        localId: Long,
        stack: EditHistoryStack<BuildObjectSnapshot>,
    ): Int {
        val readResult = runCatching { store.readJournal() }.getOrNull() ?: return 0
        var count = 0
        for (entry in readResult.entries) {
            if (entry.localId != localId) continue
            val before = decodeSnapshot(entry.beforeJson) ?: continue
            val after = decodeSnapshot(entry.afterJson) ?: continue
            stack.recordTransition(before, after)
            count++
        }
        return count
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS = 250L

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }

        internal fun encodeSnapshot(snapshot: BuildObjectSnapshot): String = json.encodeToString(snapshotToDto(snapshot))

        internal fun decodeSnapshot(rawJson: String): BuildObjectSnapshot? = runCatching {
            dtoToSnapshot(json.decodeFromString<JournalBuildObjectSnapshotDto>(rawJson))
        }.getOrNull()

        private fun snapshotToDto(s: BuildObjectSnapshot): JournalBuildObjectSnapshotDto = JournalBuildObjectSnapshotDto(
            position = JournalVec3Dto(s.position.x, s.position.y, s.position.z),
            rotationEulerDeg = JournalVec3Dto(s.rotationEulerDeg.x, s.rotationEulerDeg.y, s.rotationEulerDeg.z),
            scale = JournalVec3Dto(s.scale.x, s.scale.y, s.scale.z),
            params = JournalPrimParamsDto(
                pathCurve = s.params.pathCurve,
                profileCurve = s.params.profileCurve,
                pathBegin = s.params.pathBegin,
                pathEnd = s.params.pathEnd,
                pathScaleX = s.params.pathScaleX,
                pathScaleY = s.params.pathScaleY,
                shearX = s.params.shearX,
                shearY = s.params.shearY,
                twist = s.params.twist,
                twistBegin = s.params.twistBegin,
                radiusOffset = s.params.radiusOffset,
                taperX = s.params.taperX,
                taperY = s.params.taperY,
                revolutions = s.params.revolutions,
                skew = s.params.skew,
                profileBegin = s.params.profileBegin,
                profileEnd = s.params.profileEnd,
                profileHollow = s.params.profileHollow,
            ),
            texture = JournalTextureSnapshotDto(
                defaultFace = faceToDto(s.texture.default),
                explicitFaces = s.texture.explicitFaces.entries.associate { (k, v) -> k.toString() to faceToDto(v) },
            ),
            features = JournalFeaturesSnapshotDto(
                light = s.features.light?.let {
                    JournalLightDto(it.colorR, it.colorG, it.colorB, it.intensity, it.radius, it.falloff, it.cutoff)
                },
                lightImage = s.features.lightImage?.let {
                    JournalLightImageDto(it.texture.toString(), it.fov, it.focus, it.ambiance)
                },
                flexible = s.features.flexible?.let {
                    JournalFlexibleDto(
                        softness = it.softness,
                        gravity = it.gravity,
                        drag = it.drag,
                        wind = it.wind,
                        tension = it.tension,
                        force = JournalVec3Dto(it.force.x, it.force.y, it.force.z),
                    )
                },
                physicsData = s.features.physicsData?.let {
                    JournalPhysicsDto(it.physicsShapeType, it.density, it.friction, it.restitution, it.gravityMultiplier)
                },
                reflectionProbe = s.features.reflectionProbe?.let {
                    JournalReflectionProbeDto(
                        ambiance = it.ambiance,
                        clipDistance = it.clipDistance,
                        isBox = it.isBox,
                        isDynamic = it.isDynamic,
                        isMirror = it.isMirror,
                    )
                },
                isAnimesh = s.features.isAnimesh,
                physicalMaterial = s.features.physicalMaterial,
            ),
            flags = JournalFlagsDto(
                physics = s.flags.physics,
                temporary = s.flags.temporary,
                phantom = s.flags.phantom,
                castShadows = s.flags.castShadows,
            ),
            sale = JournalSaleDto(
                saleType = s.sale.saleType,
                salePrice = s.sale.salePrice,
            ),
            kind = s.kind.name,
            legacyMaterial = JournalLegacyMaterialSnapshotDto(
                faces = s.legacyMaterial.faces.entries.associate { (k, v) ->
                    k.toString() to legacyMaterialToDto(v)
                },
            ),
            pbrMaterial = JournalPbrMaterialSnapshotDto(
                baseMaterialIds = s.pbrMaterial.baseMaterialIds.entries.associate { (k, v) ->
                    k.toString() to v.toString()
                },
                overridesGltfJson = s.pbrMaterial.overrides.entries.associate { (k, v) ->
                    k.toString() to v.toGltfJson()
                },
            ),
            sculpt = s.sculpt?.let { JournalSculptDto(it.assetId.toString(), it.type) },
        )

        private fun dtoToSnapshot(dto: JournalBuildObjectSnapshotDto): BuildObjectSnapshot = BuildObjectSnapshot(
            position = Vec3(dto.position.x, dto.position.y, dto.position.z),
            rotationEulerDeg = Vec3(dto.rotationEulerDeg.x, dto.rotationEulerDeg.y, dto.rotationEulerDeg.z),
            scale = Vec3(dto.scale.x, dto.scale.y, dto.scale.z),
            params = PrimParams(
                pathCurve = dto.params.pathCurve,
                profileCurve = dto.params.profileCurve,
                pathBegin = dto.params.pathBegin,
                pathEnd = dto.params.pathEnd,
                pathScaleX = dto.params.pathScaleX,
                pathScaleY = dto.params.pathScaleY,
                shearX = dto.params.shearX,
                shearY = dto.params.shearY,
                twist = dto.params.twist,
                twistBegin = dto.params.twistBegin,
                radiusOffset = dto.params.radiusOffset,
                taperX = dto.params.taperX,
                taperY = dto.params.taperY,
                revolutions = dto.params.revolutions,
                skew = dto.params.skew,
                profileBegin = dto.params.profileBegin,
                profileEnd = dto.params.profileEnd,
                profileHollow = dto.params.profileHollow,
            ),
            texture = BuildTextureSnapshot(
                default = dtoToFace(dto.texture.defaultFace),
                explicitFaces = dto.texture.explicitFaces.entries.mapNotNull { (k, v) ->
                    k.toIntOrNull()?.let { idx -> idx to dtoToFace(v) }
                }.toMap(),
            ),
            features = BuildFeaturesSnapshot(
                light = dto.features.light?.let {
                    LightParams(it.colorR, it.colorG, it.colorB, it.intensity, it.radius, it.falloff, it.cutoff)
                },
                lightImage = dto.features.lightImage?.let {
                    LightImageParams(UUID.fromString(it.texture), it.fov, it.focus, it.ambiance)
                },
                flexible = dto.features.flexible?.let {
                    FlexibleParams(
                        softness = it.softness,
                        gravity = it.gravity,
                        drag = it.drag,
                        wind = it.wind,
                        tension = it.tension,
                        force = Vec3(it.force.x, it.force.y, it.force.z),
                    )
                },
                physicsData = dto.features.physicsData?.let {
                    ObjectPhysicsData(it.physicsShapeType, it.density, it.friction, it.restitution, it.gravityMultiplier)
                },
                reflectionProbe = dto.features.reflectionProbe?.let {
                    ReflectionProbeParams(
                        ambiance = it.ambiance,
                        clipDistance = it.clipDistance,
                        isBox = it.isBox,
                        isDynamic = it.isDynamic,
                        isMirror = it.isMirror,
                    )
                },
                isAnimesh = dto.features.isAnimesh,
                physicalMaterial = dto.features.physicalMaterial,
            ),
            flags = BuildObjectFlagsSnapshot(
                physics = dto.flags.physics,
                temporary = dto.flags.temporary,
                phantom = dto.flags.phantom,
                castShadows = dto.flags.castShadows,
            ),
            sale = BuildSaleSnapshot(
                saleType = dto.sale.saleType,
                salePrice = dto.sale.salePrice,
            ),
            kind = runCatching { BuildEditKind.valueOf(dto.kind) }.getOrDefault(BuildEditKind.TRANSFORM),
            legacyMaterial = BuildLegacyMaterialSnapshot(
                faces = dto.legacyMaterial.faces.entries.mapNotNull { (k, v) ->
                    k.toIntOrNull()?.let { idx -> idx to dtoToLegacyMaterial(v) }
                }.toMap(),
            ),
            pbrMaterial = BuildPbrMaterialSnapshot(
                baseMaterialIds = dto.pbrMaterial.baseMaterialIds.entries.mapNotNull { (k, v) ->
                    val idx = k.toIntOrNull() ?: return@mapNotNull null
                    val uuid = runCatching { UUID.fromString(v) }.getOrNull() ?: return@mapNotNull null
                    idx to uuid
                }.toMap(),
                overrides = dto.pbrMaterial.overridesGltfJson.entries.mapNotNull { (k, v) ->
                    val idx = k.toIntOrNull() ?: return@mapNotNull null
                    val mat = runCatching { GltfMaterial.parseGltf(v) }.getOrNull() ?: return@mapNotNull null
                    idx to mat
                }.toMap(),
            ),
            sculpt = dto.sculpt?.let {
                runCatching { SculptInfo(UUID.fromString(it.assetId), it.type) }.getOrNull()
            },
        )

        private fun legacyMaterialToDto(m: LegacyMaterial): JournalLegacyMaterialDto = JournalLegacyMaterialDto(
            normalMapId = m.normMap?.toString(),
            normalTransform = JournalLegacyTextureTransformDto(
                repeatU = m.normTransform.scaleU,
                repeatV = m.normTransform.scaleV,
                offsetU = m.normTransform.offsetU,
                offsetV = m.normTransform.offsetV,
                rotation = m.normTransform.rotation,
            ),
            specularMapId = m.specMap?.toString(),
            specularTransform = JournalLegacyTextureTransformDto(
                repeatU = m.specTransform.scaleU,
                repeatV = m.specTransform.scaleV,
                offsetU = m.specTransform.offsetU,
                offsetV = m.specTransform.offsetV,
                rotation = m.specTransform.rotation,
            ),
            specularColor = listOf(m.specColorR, m.specColorG, m.specColorB, m.specColorA),
            specularExponent = m.specExp,
            environmentIntensity = m.envIntensity,
            diffuseAlphaMode = m.diffuseAlphaMode.wireValue,
            alphaMaskCutoff = m.alphaMaskCutoff,
        )

        private fun dtoToLegacyMaterial(dto: JournalLegacyMaterialDto): LegacyMaterial = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.fromWire(dto.diffuseAlphaMode),
            alphaMaskCutoff = dto.alphaMaskCutoff,
            normMap = dto.normalMapId?.let { runCatching { UUID.fromString(it) }.getOrNull() },
            normTransform = TextureTransform(
                offsetU = dto.normalTransform.offsetU,
                offsetV = dto.normalTransform.offsetV,
                scaleU = dto.normalTransform.repeatU,
                scaleV = dto.normalTransform.repeatV,
                rotation = dto.normalTransform.rotation,
            ),
            specMap = dto.specularMapId?.let { runCatching { UUID.fromString(it) }.getOrNull() },
            specTransform = TextureTransform(
                offsetU = dto.specularTransform.offsetU,
                offsetV = dto.specularTransform.offsetV,
                scaleU = dto.specularTransform.repeatU,
                scaleV = dto.specularTransform.repeatV,
                rotation = dto.specularTransform.rotation,
            ),
            specColorR = dto.specularColor.getOrNull(0) ?: 1f,
            specColorG = dto.specularColor.getOrNull(1) ?: 1f,
            specColorB = dto.specularColor.getOrNull(2) ?: 1f,
            specColorA = dto.specularColor.getOrNull(3) ?: 1f,
            specExp = dto.specularExponent,
            envIntensity = dto.environmentIntensity,
        )

        private fun faceToDto(f: FaceAppearance): JournalFaceDto = JournalFaceDto(
            textureId = f.textureId.toString(),
            color = f.color.toList(),
            repeatU = f.repeatU,
            repeatV = f.repeatV,
            glow = f.glow,
            offsetU = f.offsetU,
            offsetV = f.offsetV,
            rotation = f.rotation,
            fullbright = f.fullbright,
            materialId = f.materialId.toString(),
            bumpiness = f.bumpiness,
            shininess = f.shininess,
            texGen = f.texGen,
            hasMedia = f.hasMedia,
            mediaReservedFlags = f.mediaReservedFlags,
        )

        private fun dtoToFace(dto: JournalFaceDto): FaceAppearance = FaceAppearance(
            textureId = UUID.fromString(dto.textureId),
            color = FloatArray(4) { i -> dto.color.getOrNull(i) ?: 1f },
            repeatU = dto.repeatU,
            repeatV = dto.repeatV,
            glow = dto.glow,
            offsetU = dto.offsetU,
            offsetV = dto.offsetV,
            rotation = dto.rotation,
            fullbright = dto.fullbright,
            materialId = dto.materialId?.let(UUID::fromString) ?: FaceAppearance.NULL_ID,
            bumpiness = dto.bumpiness,
            shininess = dto.shininess,
            texGen = dto.texGen,
            hasMedia = dto.hasMedia,
            mediaReservedFlags = dto.mediaReservedFlags,
        )
    }
}

/**
 * Access-ordered LRU cache bounding the number of tracked per-object [EditHistoryStack] instances
 * held in memory by `BuildStudioSheet`, with `onTrimMemory` eviction of non-active objects.
 */
internal class BoundedBuildHistoryCache(
    val maxTrackedObjects: Int = DeviceTierDefaults.STANDARD_BUILD_STUDIO_MAX_TRACKED_UNDO_OBJECTS,
) {
    init {
        require(maxTrackedObjects >= 1) { "maxTrackedObjects must be >= 1, was $maxTrackedObjects" }
    }

    private val stacks = LinkedHashMap<Long, EditHistoryStack<BuildObjectSnapshot>>(16, 0.75f, true)

    val size: Int
        get() = stacks.size

    fun trackedObjectIds(): Set<Long> = stacks.keys.toSet()

    fun get(localId: Long): EditHistoryStack<BuildObjectSnapshot>? = stacks[localId]

    fun getOrCreate(
        localId: Long,
        maxCapacity: Int = EditHistoryStack.DEFAULT_CAPACITY,
    ): EditHistoryStack<BuildObjectSnapshot> {
        val existing = stacks[localId]
        if (existing != null) return existing
        val created = EditHistoryStack<BuildObjectSnapshot>(maxCapacity = maxCapacity)
        stacks[localId] = created
        evictOverflow(protectedLocalId = localId)
        return created
    }

    /**
     * Merges asynchronously hydrated stacks into the cache. If an entry already exists for an ID
     * (for example the currently selected object) and has no live edits yet, restores its snapshots
     * in place so existing Compose references observe the hydrated undo history immediately.
     */
    fun mergeHydrated(
        hydrated: Map<Long, EditHistoryStack<BuildObjectSnapshot>>,
        activeLocalId: Long? = null,
    ) {
        for ((localId, hydratedStack) in hydrated) {
            if (hydratedStack.isEmpty) continue
            val existing = stacks[localId]
            if (existing == null) {
                stacks[localId] = hydratedStack
            } else if (existing.isEmpty) {
                existing.restore(hydratedStack.snapshots(), hydratedStack.cursorIndex)
            }
        }
        evictOverflow(protectedLocalId = activeLocalId)
    }

    /** Clears all tracked object stacks except [activeLocalId], returning the number evicted. */
    fun trimNonActive(activeLocalId: Long?): Int {
        var removed = 0
        val iterator = stacks.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key != activeLocalId) {
                iterator.remove()
                removed += 1
            }
        }
        return removed
    }

    private fun evictOverflow(protectedLocalId: Long?) {
        while (stacks.size > maxTrackedObjects) {
            val candidateKey = stacks.keys.firstOrNull { it != protectedLocalId } ?: stacks.keys.firstOrNull() ?: break
            val _ = stacks.remove(candidateKey)
        }
    }
}

internal val ViewerHost.buildStudioTrimEvent: kotlinx.coroutines.flow.StateFlow<ViewerHost.MemoryTrimEvent>
    get() = dressingRoomTrimEvent

internal data class BuildStudioUndoState(
    val journal: BuildStudioUndoJournal,
    val historyByObject: BoundedBuildHistoryCache,
    val hydrationRevision: Int,
    val isLocalGridSession: Boolean,
)

@Composable
internal fun rememberBuildStudioUndoState(
    context: Context,
    host: ViewerHost,
    selectedObjectId: Long?,
): BuildStudioUndoState {
    val activeGrid by host.activeGrid.collectAsStateWithLifecycle()
    val isLocalGridSession = activeGrid.key == Grid.LOCAL.key
    val tierDefaults = host.prefs.deviceTierDefaults
    val undoJournal = rememberBuildStudioUndoJournal(context, tierDefaults)
    val historyByObject = remember(undoJournal, tierDefaults.buildStudioMaxTrackedUndoObjects) {
        BoundedBuildHistoryCache(maxTrackedObjects = tierDefaults.buildStudioMaxTrackedUndoObjects)
    }
    var hydrationRevision by remember(undoJournal) { mutableIntStateOf(0) }
    LaunchedEffect(undoJournal, isLocalGridSession) {
        if (!isLocalGridSession) return@LaunchedEffect
        val hydrated = undoJournal.hydrate()
        if (hydrated.isNotEmpty()) {
            historyByObject.mergeHydrated(hydrated, activeLocalId = selectedObjectId)
            hydrationRevision += 1
        }
    }
    val buildStudioTrimEvent by host.buildStudioTrimEvent.collectAsStateWithLifecycle()
    LaunchedEffect(buildStudioTrimEvent.sequence) {
        if (buildStudioTrimEvent.sequence > 0L) {
            val evicted = historyByObject.trimNonActive(selectedObjectId)
            if (evicted > 0) {
                hydrationRevision += 1
            }
        }
    }
    return BuildStudioUndoState(
        journal = undoJournal,
        historyByObject = historyByObject,
        hydrationRevision = hydrationRevision,
        isLocalGridSession = isLocalGridSession,
    )
}

@Composable
internal fun rememberBuildStudioUndoJournal(
    context: Context,
    tierDefaults: DeviceTierDefaults = LocalGridRuntime.resolveDeviceTierDefaults(context),
): BuildStudioUndoJournal {
    val filesDir = context.filesDir
    return remember(filesDir, tierDefaults.tier) {
        BuildStudioUndoJournal(
            store = LocalGridRuntime.studioUndoJournalStore(filesDir, tierDefaults),
            maxTrackedObjects = tierDefaults.buildStudioMaxTrackedUndoObjects,
        )
    }
}

@Serializable
private data class JournalVec3Dto(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f)

@Serializable
private data class JournalPrimParamsDto(
    val pathCurve: Int = 0x10,
    val profileCurve: Int = 1,
    val pathBegin: Float = 0f,
    val pathEnd: Float = 1f,
    val pathScaleX: Float = 1f,
    val pathScaleY: Float = 1f,
    val shearX: Float = 0f,
    val shearY: Float = 0f,
    val twist: Float = 0f,
    val twistBegin: Float = 0f,
    val radiusOffset: Float = 0f,
    val taperX: Float = 0f,
    val taperY: Float = 0f,
    val revolutions: Float = 1f,
    val skew: Float = 0f,
    val profileBegin: Float = 0f,
    val profileEnd: Float = 1f,
    val profileHollow: Float = 0f,
)

@Serializable
private data class JournalFaceDto(
    val textureId: String = FaceAppearance.BLANK_ID.toString(),
    val color: List<Float> = listOf(1f, 1f, 1f, 1f),
    val repeatU: Float = 1f,
    val repeatV: Float = 1f,
    val glow: Float = 0f,
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
    val rotation: Float = 0f,
    val fullbright: Boolean = false,
    val materialId: String? = null,
    val bumpiness: Int = 0,
    val shininess: Int = 0,
    val texGen: Int = FaceAppearance.TEX_GEN_DEFAULT,
    val hasMedia: Boolean = false,
    val mediaReservedFlags: Int = 0,
)

@Serializable
private data class JournalTextureSnapshotDto(
    val defaultFace: JournalFaceDto,
    val explicitFaces: Map<String, JournalFaceDto> = emptyMap(),
)

@Serializable
private data class JournalLightDto(
    val colorR: Float,
    val colorG: Float,
    val colorB: Float,
    val intensity: Float,
    val radius: Float,
    val falloff: Float,
    val cutoff: Float,
)

@Serializable
private data class JournalLightImageDto(
    val texture: String,
    val fov: Float,
    val focus: Float,
    val ambiance: Float,
)

@Serializable
private data class JournalFlexibleDto(
    val softness: Int = 2,
    val gravity: Float = 0.3f,
    val drag: Float = 2.0f,
    val wind: Float = 0.0f,
    val tension: Float = 1.0f,
    val force: JournalVec3Dto = JournalVec3Dto(),
)

@Serializable
private data class JournalPhysicsDto(
    val physicsShapeType: Int = ObjectPhysicsData.PHYSICS_SHAPE_PRIM,
    val density: Float = ObjectPhysicsData.DEFAULT_DENSITY,
    val friction: Float = ObjectPhysicsData.DEFAULT_FRICTION,
    val restitution: Float = ObjectPhysicsData.DEFAULT_RESTITUTION,
    val gravityMultiplier: Float = ObjectPhysicsData.DEFAULT_GRAVITY_MULTIPLIER,
)

@Serializable
private data class JournalReflectionProbeDto(
    val ambiance: Float = 0f,
    val clipDistance: Float = 0f,
    val isBox: Boolean = false,
    val isDynamic: Boolean = false,
    val isMirror: Boolean = false,
)

@Serializable
private data class JournalFeaturesSnapshotDto(
    val light: JournalLightDto? = null,
    val lightImage: JournalLightImageDto? = null,
    val flexible: JournalFlexibleDto? = null,
    val physicsData: JournalPhysicsDto? = null,
    val reflectionProbe: JournalReflectionProbeDto? = null,
    val isAnimesh: Boolean = false,
    val physicalMaterial: Int = PhysicalMaterial.WOOD,
)

@Serializable
private data class JournalFlagsDto(
    val physics: Boolean = false,
    val temporary: Boolean = false,
    val phantom: Boolean = false,
    val castShadows: Boolean = true,
)

@Serializable
private data class JournalSaleDto(
    val saleType: Int = 0,
    val salePrice: Int = 0,
)

@Serializable
private data class JournalLegacyTextureTransformDto(
    val repeatU: Float = 1f,
    val repeatV: Float = 1f,
    val offsetU: Float = 0f,
    val offsetV: Float = 0f,
    val rotation: Float = 0f,
)

@Serializable
private data class JournalLegacyMaterialDto(
    val normalMapId: String? = null,
    val normalTransform: JournalLegacyTextureTransformDto = JournalLegacyTextureTransformDto(),
    val specularMapId: String? = null,
    val specularTransform: JournalLegacyTextureTransformDto = JournalLegacyTextureTransformDto(),
    val specularColor: List<Float> = listOf(1f, 1f, 1f, 1f),
    val specularExponent: Int = 51,
    val environmentIntensity: Int = 0,
    val diffuseAlphaMode: Int = LegacyAlphaMode.BLEND.wireValue,
    val alphaMaskCutoff: Int = 0,
)

@Serializable
private data class JournalLegacyMaterialSnapshotDto(
    val faces: Map<String, JournalLegacyMaterialDto> = emptyMap(),
)

@Serializable
private data class JournalPbrMaterialSnapshotDto(
    val baseMaterialIds: Map<String, String> = emptyMap(),
    val overridesGltfJson: Map<String, String> = emptyMap(),
)

@Serializable
private data class JournalSculptDto(
    val assetId: String,
    val type: Int,
)

@Serializable
private data class JournalBuildObjectSnapshotDto(
    val position: JournalVec3Dto,
    val rotationEulerDeg: JournalVec3Dto,
    val scale: JournalVec3Dto,
    val params: JournalPrimParamsDto,
    val texture: JournalTextureSnapshotDto,
    val features: JournalFeaturesSnapshotDto,
    val flags: JournalFlagsDto,
    val sale: JournalSaleDto,
    val kind: String,
    val legacyMaterial: JournalLegacyMaterialSnapshotDto = JournalLegacyMaterialSnapshotDto(),
    val pbrMaterial: JournalPbrMaterialSnapshotDto = JournalPbrMaterialSnapshotDto(),
    val sculpt: JournalSculptDto? = null,
)

internal class BuildStudioExtendedFields(
    initialFlags: BuildObjectFlagsSnapshot,
    initialSaleType: Int,
    initialSalePrice: Int,
    initialTexture: BuildTextureSnapshot,
    initialFeatures: BuildFeaturesSnapshot,
    initialSnapshot: BuildObjectSnapshot?,
    initialLegacyMaterial: BuildLegacyMaterialSnapshot = BuildLegacyMaterialSnapshot(),
    initialPbrMaterial: BuildPbrMaterialSnapshot = BuildPbrMaterialSnapshot(),
) {
    var historyRevision by mutableIntStateOf(0)
    var physics by mutableStateOf(initialFlags.physics)
    var phantom by mutableStateOf(initialFlags.phantom)
    var temporary by mutableStateOf(initialFlags.temporary)
    var castShadows by mutableStateOf(initialFlags.castShadows)
    var saleType by mutableIntStateOf(initialSaleType)
    var salePrice by mutableStateOf(initialSalePrice.toString())
    var textureSnapshot by mutableStateOf(initialTexture)
    var featuresSnapshot by mutableStateOf(initialFeatures)
    var legacyMaterialSnapshot by mutableStateOf(initialLegacyMaterial)
    var pbrMaterialSnapshot by mutableStateOf(initialPbrMaterial)
    var lastAppliedSnapshot by mutableStateOf(initialSnapshot)

    fun currentFlags(): BuildObjectFlagsSnapshot = BuildObjectFlagsSnapshot(
        physics = physics,
        temporary = temporary,
        phantom = phantom,
        castShadows = castShadows,
    )

    fun applyExtended(snapshot: BuildObjectSnapshot) {
        physics = snapshot.flags.physics
        temporary = snapshot.flags.temporary
        phantom = snapshot.flags.phantom
        castShadows = snapshot.flags.castShadows
        saleType = snapshot.sale.saleType
        salePrice = snapshot.sale.salePrice.toString()
        textureSnapshot = snapshot.texture
        featuresSnapshot = snapshot.features
        legacyMaterialSnapshot = snapshot.legacyMaterial
        pbrMaterialSnapshot = snapshot.pbrMaterial
        lastAppliedSnapshot = snapshot
    }

    fun recordTransition(
        history: EditHistoryStack<BuildObjectSnapshot>?,
        baselineObject: SimObject?,
        initialEuler: Vec3,
        shapeParams: PrimParams,
        kind: BuildEditKind,
        sculpt: SculptInfo? = baselineObject?.sculpt,
        beforeTransform: (BuildObjectSnapshot) -> BuildObjectSnapshot = { it },
        afterTransform: (BuildObjectSnapshot) -> BuildObjectSnapshot,
        onRecorded: ((BuildObjectSnapshot, BuildObjectSnapshot) -> Unit)? = null,
    ) {
        val base = lastAppliedSnapshot ?: baselineObject?.let { obj ->
            BuildObjectSnapshot(
                position = obj.position,
                rotationEulerDeg = initialEuler,
                scale = obj.scale,
                params = shapeParams,
                texture = textureSnapshot,
                features = featuresSnapshot,
                flags = currentFlags(),
                sale = BuildSaleSnapshot(
                    saleType = saleType,
                    salePrice = salePrice.toIntOrNull() ?: 0,
                ),
                kind = kind,
                legacyMaterial = legacyMaterialSnapshot,
                pbrMaterial = pbrMaterialSnapshot,
                sculpt = sculpt,
            )
        } ?: return
        val preSnapshot = beforeTransform(base)
        val afterState = afterTransform(preSnapshot)
        if (afterState == preSnapshot) return
        val postSnapshot = afterState.copy(kind = kind)
        history?.recordTransition(preSnapshot, postSnapshot)
        onRecorded?.invoke(preSnapshot, postSnapshot)
        lastAppliedSnapshot = postSnapshot
        historyRevision += 1
    }
}
