package app.linkpoint.core.scene

import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** Coordinate reference frame for Build Studio transform nudges, snapping, and stretching. */
enum class BuildCoordinateFrame {
    WORLD,
    LOCAL,
    REFERENCE,
    ;

    /** Cycles coordinate frames in HUD order: World -> Local -> Reference -> World. */
    fun next(): BuildCoordinateFrame = when (this) {
        WORLD -> LOCAL
        LOCAL -> REFERENCE
        REFERENCE -> WORLD
    }

    companion object {
        fun fromKey(raw: String?): BuildCoordinateFrame = entries.firstOrNull {
            it.name.equals(raw?.trim(), ignoreCase = true)
        } ?: WORLD
    }
}

/** Orthogonal axis selector for transform nudging. */
enum class TransformAxis {
    X,
    Y,
    Z,
}

/**
 * Persisted Build Studio grid snapping, precision, and stretch settings modeled on Firestorm
 * `floater_tools.xml` and `floater_build_options.xml`.
 */
data class BuildGridSettings(
    val frame: BuildCoordinateFrame = BuildCoordinateFrame.WORLD,
    val snapEnabled: Boolean = false,
    val gridUnitMeters: Float = DEFAULT_GRID_UNIT_METERS,
    val snapToSubUnits: Boolean = false,
    val rotationStepDegrees: Float = DEFAULT_ROTATION_STEP_DEGREES,
    val decimalPrecision: Int = DEFAULT_DECIMAL_PRECISION,
    val stretchBothSides: Boolean = true,
    val stretchTextures: Boolean = false,
    val selectOwnedOnly: Boolean = false,
    val selectMovableOnly: Boolean = false,
    val limitSelectDistance: Boolean = true,
    val maxSelectDistanceMeters: Float = DEFAULT_MAX_SELECT_DISTANCE_METERS,
    val showLightRadius: Boolean = false,
    val showHiddenSelection: Boolean = false,
    val editAxisAtRoot: Boolean = false,
    val selectBySurrounding: Boolean = false,
) {
    /** Effective linear grid step in meters (halved when [snapToSubUnits] is enabled). */
    val effectiveLinearStepMeters: Float
        get() {
            val unit = sanitizeGridUnit(gridUnitMeters)
            return if (snapToSubUnits) unit / SUB_UNIT_DIVISOR else unit
        }

    /** True when any build-mode selection filter is active. */
    val hasActiveSelectionFilters: Boolean
        get() = selectOwnedOnly || selectMovableOnly || limitSelectDistance

    /** Returns a copy with all numeric fields clamped to Firestorm-compatible valid ranges. */
    fun sanitized(): BuildGridSettings = copy(
        gridUnitMeters = sanitizeGridUnit(gridUnitMeters),
        rotationStepDegrees = sanitizeRotationStep(rotationStepDegrees),
        decimalPrecision = sanitizeDecimalPrecision(decimalPrecision),
        maxSelectDistanceMeters = sanitizeMaxSelectDistance(maxSelectDistanceMeters),
    )

    companion object {
        const val MIN_GRID_UNIT_METERS: Float = 0.01f
        const val MAX_GRID_UNIT_METERS: Float = 5.0f
        const val DEFAULT_GRID_UNIT_METERS: Float = 0.5f

        const val MIN_ROTATION_STEP_DEGREES: Float = 0.01f
        const val MAX_ROTATION_STEP_DEGREES: Float = 359.99f
        const val DEFAULT_ROTATION_STEP_DEGREES: Float = 15.0f

        const val MIN_DECIMAL_PRECISION: Int = 0
        const val MAX_DECIMAL_PRECISION: Int = 7
        const val DEFAULT_DECIMAL_PRECISION: Int = 3

        const val MIN_MAX_SELECT_DISTANCE_METERS: Float = 1.0f
        const val MAX_MAX_SELECT_DISTANCE_METERS: Float = 256.0f
        const val DEFAULT_MAX_SELECT_DISTANCE_METERS: Float = 128.0f

        const val SUB_UNIT_DIVISOR: Float = 2.0f

        fun sanitizeGridUnit(value: Float): Float = if (value.isFinite()) {
            value.coerceIn(MIN_GRID_UNIT_METERS, MAX_GRID_UNIT_METERS)
        } else {
            DEFAULT_GRID_UNIT_METERS
        }

        fun sanitizeRotationStep(value: Float): Float = if (value.isFinite()) {
            value.coerceIn(MIN_ROTATION_STEP_DEGREES, MAX_ROTATION_STEP_DEGREES)
        } else {
            DEFAULT_ROTATION_STEP_DEGREES
        }

        fun sanitizeDecimalPrecision(value: Int): Int = value.coerceIn(MIN_DECIMAL_PRECISION, MAX_DECIMAL_PRECISION)

        fun sanitizeMaxSelectDistance(value: Float): Float = if (value.isFinite()) {
            value.coerceIn(MIN_MAX_SELECT_DISTANCE_METERS, MAX_MAX_SELECT_DISTANCE_METERS)
        } else {
            DEFAULT_MAX_SELECT_DISTANCE_METERS
        }
    }
}

/** Origin and orientation defining a 3D coordinate frame. */
data class FrameBasis(
    val origin: Vec3,
    val rotation: Quat,
) {
    companion object {
        val WORLD = FrameBasis(origin = Vec3.ZERO, rotation = Quat.IDENTITY)
    }
}

/** Result of a single-side or both-sides prim stretch calculation. */
data class StretchTransformResult(
    val position: Vec3,
    val scale: Vec3,
    val scaleDelta: Vec3,
    val positionOffset: Vec3,
)

/** Geometry feature kind for deterministic world-space snapping. */
enum class GeometrySnapKind {
    VERTEX,
    EDGE_MIDPOINT,
    FACE_CENTER,
    FACE_NORMAL,
    PIVOT,
}

/**
 * Deterministic world-space geometry snap target extracted from a [PrimMesh], [WorldAabb]
 * fallback, or custom pivot.
 */
data class GeometrySnapTarget(
    val kind: GeometrySnapKind,
    val position: Vec3,
    val normal: Vec3? = null,
    val sourceLocalId: Long = 0L,
    val faceIndex: Int = -1,
)

/** Nearest matching [GeometrySnapTarget] within a snap query radius. */
data class GeometrySnapMatch(
    val target: GeometrySnapTarget,
    val distance: Float,
)

/**
 * Pure-Kotlin coordinate frame conversion, grid quantization, geometry snap target extraction,
 * single-side stretch offset, and proportional default-face texture repeat solver for Build Studio.
 */
object BuildTransformGridSolver {
    const val MIN_PRIM_SIZE_METERS: Float = 0.01f
    const val MAX_PRIM_SIZE_METERS: Float = 64.0f
    const val DEFAULT_GEOMETRY_SNAP_RADIUS_METERS: Float = 0.25f
    val ALL_GEOMETRY_SNAP_KINDS: Set<GeometrySnapKind> = GeometrySnapKind.entries.toSet()
    private const val SCALE_RATIO_EPSILON: Float = 1e-5f
    private const val MIN_SCALE_DENOMINATOR: Float = 1e-4f
    private const val MIN_TEXTURE_REPEAT: Float = 0.001f
    private const val MAX_TEXTURE_REPEAT: Float = 1000.0f
    private const val DEGENERATE_TRIANGLE_AREA_EPSILON: Float = 1e-6f
    private const val DEGENERATE_EDGE_LEN_SQ_EPSILON: Float = 1e-10f
    private const val SNAP_DEDUP_QUANTUM: Double = 1e4
    private const val SNAP_DISTANCE_TIE_EPSILON: Float = 1e-5f

    /**
     * Resolves the active [FrameBasis] for [frame]:
     * - [BuildCoordinateFrame.WORLD]: region origin and identity rotation.
     * - [BuildCoordinateFrame.LOCAL]: [objectPosition] and normalized [objectRotation].
     * - [BuildCoordinateFrame.REFERENCE]: [referencePosition] and normalized [referenceRotation],
     *   falling back to [FrameBasis.WORLD] when no reference object is available.
     */
    fun resolveFrameBasis(
        frame: BuildCoordinateFrame,
        objectPosition: Vec3,
        objectRotation: Quat,
        referencePosition: Vec3? = null,
        referenceRotation: Quat? = null,
    ): FrameBasis = when (frame) {
        BuildCoordinateFrame.WORLD -> FrameBasis.WORLD

        BuildCoordinateFrame.LOCAL -> FrameBasis(
            origin = objectPosition,
            rotation = objectRotation.normalized(),
        )

        BuildCoordinateFrame.REFERENCE -> if (referencePosition != null && referenceRotation != null) {
            FrameBasis(
                origin = referencePosition,
                rotation = referenceRotation.normalized(),
            )
        } else {
            FrameBasis.WORLD
        }
    }

    /** Converts a world-space point into [basis] coordinates. */
    fun worldToFramePosition(worldPosition: Vec3, basis: FrameBasis): Vec3 = basis.rotation.normalized().inverse().rotate(worldPosition - basis.origin)

    /** Converts a point in [basis] coordinates back to world space. */
    fun frameToWorldPosition(framePosition: Vec3, basis: FrameBasis): Vec3 = basis.origin + basis.rotation.normalized().rotate(framePosition)

    /** Converts a world-space displacement vector into [basis] coordinates. */
    fun worldToFrameDelta(worldDelta: Vec3, basis: FrameBasis): Vec3 = basis.rotation.normalized().inverse().rotate(worldDelta)

    /** Converts a displacement vector in [basis] coordinates back to world space. */
    fun frameToWorldDelta(frameDelta: Vec3, basis: FrameBasis): Vec3 = basis.rotation.normalized().rotate(frameDelta)

    /** Converts a world-space orientation into [basis] coordinates. */
    fun worldToFrameRotation(worldRotation: Quat, basis: FrameBasis): Quat = (basis.rotation.normalized().inverse() * worldRotation.normalized()).normalized()

    /** Converts an orientation in [basis] coordinates back to world space. */
    fun frameToWorldRotation(frameRotation: Quat, basis: FrameBasis): Quat = (basis.rotation.normalized() * frameRotation.normalized()).normalized()

    /** Quantizes [value] to the nearest multiple of [step], cleaning negative zero. */
    fun quantize(value: Float, step: Float): Float {
        if (!value.isFinite() || !step.isFinite() || step <= 0f) return value
        val quantized = (round(value.toDouble() / step.toDouble()) * step.toDouble()).toFloat()
        return if (quantized == 0f) 0f else quantized
    }

    /** Quantizes [value] using [settings]'s effective linear grid step when snapping is enabled. */
    fun snapScalar(value: Float, settings: BuildGridSettings): Float {
        if (!settings.snapEnabled) return value
        return quantize(value, settings.effectiveLinearStepMeters)
    }

    /** Quantizes each component of [vector] using [settings]'s effective linear grid step when snapping is enabled. */
    fun snapVec3(vector: Vec3, settings: BuildGridSettings): Vec3 {
        if (!settings.snapEnabled) return vector
        val step = settings.effectiveLinearStepMeters
        return Vec3(
            x = quantize(vector.x, step),
            y = quantize(vector.y, step),
            z = quantize(vector.z, step),
        )
    }

    /** Snaps [worldPosition] to the grid defined in [basis] when snapping is enabled. */
    fun snapPositionInFrame(
        worldPosition: Vec3,
        basis: FrameBasis,
        settings: BuildGridSettings,
    ): Vec3 {
        if (!settings.snapEnabled) return worldPosition
        val framePos = worldToFramePosition(worldPosition, basis)
        val snappedFrame = snapVec3(framePos, settings)
        return frameToWorldPosition(snappedFrame, basis)
    }

    /**
     * Nudges [worldPosition] by [direction] (`+1` or `-1`) times [stepMeters] along [axis] of
     * [basis]. When [settings.snapEnabled] is true, the nudged axis coordinate in [basis] is
     * quantized to [settings.effectiveLinearStepMeters] before converting back to world space.
     */
    fun nudgePositionAlongFrameAxis(
        worldPosition: Vec3,
        axis: TransformAxis,
        direction: Int,
        basis: FrameBasis,
        stepMeters: Float,
        settings: BuildGridSettings,
    ): Vec3 {
        val effectiveStep = if (settings.snapEnabled) {
            settings.effectiveLinearStepMeters
        } else {
            stepMeters.takeIf { it.isFinite() && it > 0f } ?: settings.effectiveLinearStepMeters
        }
        val delta = direction * effectiveStep
        val framePos = worldToFramePosition(worldPosition, basis)
        val nextAxisVal = when (axis) {
            TransformAxis.X -> framePos.x + delta
            TransformAxis.Y -> framePos.y + delta
            TransformAxis.Z -> framePos.z + delta
        }
        val finalAxisVal = if (settings.snapEnabled) quantize(nextAxisVal, effectiveStep) else nextAxisVal
        val nextFramePos = when (axis) {
            TransformAxis.X -> framePos.copy(x = finalAxisVal)
            TransformAxis.Y -> framePos.copy(y = finalAxisVal)
            TransformAxis.Z -> framePos.copy(z = finalAxisVal)
        }
        return frameToWorldPosition(nextFramePos, basis)
    }

    /** Snaps [size] to the active grid step (when enabled) and clamps to valid Second Life prim bounds. */
    fun snapSize(
        size: Vec3,
        settings: BuildGridSettings,
        minSize: Float = MIN_PRIM_SIZE_METERS,
        maxSize: Float = MAX_PRIM_SIZE_METERS,
    ): Vec3 {
        val snapped = snapVec3(size, settings)
        return Vec3(
            x = snapped.x.coerceIn(minSize, maxSize),
            y = snapped.y.coerceIn(minSize, maxSize),
            z = snapped.z.coerceIn(minSize, maxSize),
        )
    }

    /** Snaps Euler rotation angles (degrees) to [BuildGridSettings.rotationStepDegrees] when snapping is enabled. */
    fun snapRotationDegrees(eulerDeg: Vec3, settings: BuildGridSettings): Vec3 {
        if (!settings.snapEnabled) return eulerDeg
        val step = BuildGridSettings.sanitizeRotationStep(settings.rotationStepDegrees)
        return Vec3(
            x = quantize(eulerDeg.x, step),
            y = quantize(eulerDeg.y, step),
            z = quantize(eulerDeg.z, step),
        )
    }

    /**
     * Computes the resulting position and scale when resizing a prim from [currentScale] to
     * [targetScale].
     *
     * When [stretchBothSides] is `true`, the prim center stays at [currentPosition].
     * When [stretchBothSides] is `false`, the prim center is offset by half the scale delta along
     * the active coordinate [frame] so the opposite face remains anchored.
     */
    fun computeStretchTransform(
        currentPosition: Vec3,
        currentScale: Vec3,
        targetScale: Vec3,
        objectRotation: Quat,
        frame: BuildCoordinateFrame,
        referenceRotation: Quat? = null,
        stretchBothSides: Boolean,
        anchorSign: Vec3 = Vec3(1f, 1f, 1f),
    ): StretchTransformResult {
        val clampedTarget = Vec3(
            x = targetScale.x.coerceIn(MIN_PRIM_SIZE_METERS, MAX_PRIM_SIZE_METERS),
            y = targetScale.y.coerceIn(MIN_PRIM_SIZE_METERS, MAX_PRIM_SIZE_METERS),
            z = targetScale.z.coerceIn(MIN_PRIM_SIZE_METERS, MAX_PRIM_SIZE_METERS),
        )
        val delta = clampedTarget - currentScale
        if (stretchBothSides) {
            return StretchTransformResult(
                position = currentPosition,
                scale = clampedTarget,
                scaleDelta = delta,
                positionOffset = Vec3.ZERO,
            )
        }
        val halfDelta = Vec3(
            x = delta.x * 0.5f * anchorSign.x,
            y = delta.y * 0.5f * anchorSign.y,
            z = delta.z * 0.5f * anchorSign.z,
        )
        val frameRotation = when (frame) {
            BuildCoordinateFrame.WORLD -> Quat.IDENTITY
            BuildCoordinateFrame.LOCAL -> objectRotation.normalized()
            BuildCoordinateFrame.REFERENCE -> (referenceRotation ?: objectRotation).normalized()
        }
        val positionOffset = frameRotation.rotate(halfDelta)
        return StretchTransformResult(
            position = currentPosition + positionOffset,
            scale = clampedTarget,
            scaleDelta = delta,
            positionOffset = positionOffset,
        )
    }

    /**
     * Proportionally scales `repeatU` and `repeatV` on all `TEX_GEN_DEFAULT` faces in [entry]
     * when a prim is resized from [previousScale] to [nextScale] with Stretch Textures enabled.
     *
     * Faces using [FaceAppearance.TEX_GEN_PLANAR] are left untouched (planar mapping already
     * projects in world-space meters). Per-face `hasMedia`, `mediaReservedFlags`, and `materialId`
     * are preserved.
     */
    fun computeStretchedTextureEntry(
        entry: TextureEntry,
        previousScale: Vec3,
        nextScale: Vec3,
        faceCount: Int = SimObject.DEFAULT_MAX_FACES,
    ): TextureEntry {
        val ratioX = safeScaleRatio(previousScale.x, nextScale.x)
        val ratioY = safeScaleRatio(previousScale.y, nextScale.y)
        val ratioZ = safeScaleRatio(previousScale.z, nextScale.z)
        if (abs(ratioX - 1f) < SCALE_RATIO_EPSILON &&
            abs(ratioY - 1f) < SCALE_RATIO_EPSILON &&
            abs(ratioZ - 1f) < SCALE_RATIO_EPSILON
        ) {
            return entry
        }

        val uniformScale = abs(ratioX - ratioY) < SCALE_RATIO_EPSILON && abs(ratioY - ratioZ) < SCALE_RATIO_EPSILON
        val newDefault = scaleFaceRepeatsIfDefaultMapped(entry.default, ratioX, ratioY)

        if (uniformScale) {
            val updatedExplicit = LinkedHashMap<Int, FaceAppearance>()
            for (idx in entry.explicitFaces) {
                val updatedFace = scaleFaceRepeatsIfDefaultMapped(entry.face(idx), ratioX, ratioY)
                if (updatedFace != newDefault) {
                    updatedExplicit[idx] = updatedFace
                }
            }
            return TextureEntry(newDefault, updatedExplicit)
        }

        val count = faceCount.coerceAtLeast(1)
        val allFaceIndices = LinkedHashSet<Int>()
        for (i in 0 until minOf(count, 6)) {
            val _ = allFaceIndices.add(i)
        }
        val _ = allFaceIndices.addAll(entry.explicitFaces)

        val updatedExplicit = LinkedHashMap<Int, FaceAppearance>()
        for (idx in allFaceIndices) {
            val (ru, rv) = faceAxisRatios(idx, ratioX, ratioY, ratioZ)
            val updatedFace = scaleFaceRepeatsIfDefaultMapped(entry.face(idx), ru, rv)
            if (updatedFace != newDefault) {
                updatedExplicit[idx] = updatedFace
            }
        }
        return TextureEntry(newDefault, updatedExplicit)
    }

    private fun faceAxisRatios(
        faceIndex: Int,
        ratioX: Float,
        ratioY: Float,
        ratioZ: Float,
    ): Pair<Float, Float> = when (faceIndex) {
        // Box +Z top / -Z bottom: U along X, V along Y
        0, 5 -> ratioX to ratioY

        // Box +Y north / -Y south: U along X, V along Z
        1, 3 -> ratioX to ratioZ

        // Box +X east / -X west: U along Y, V along Z
        2, 4 -> ratioY to ratioZ

        // Higher face indices (hollow / cut / mesh): scale by X/Y
        else -> ratioX to ratioY
    }

    private fun scaleFaceRepeatsIfDefaultMapped(
        face: FaceAppearance,
        ratioU: Float,
        ratioV: Float,
    ): FaceAppearance {
        if ((face.texGen and FaceAppearance.TEM_TEX_GEN_MASK) != FaceAppearance.TEX_GEN_DEFAULT) {
            return face
        }
        val nextU = scaleRepeat(face.repeatU, ratioU)
        val nextV = scaleRepeat(face.repeatV, ratioV)
        if (nextU == face.repeatU && nextV == face.repeatV) return face
        return face.copy(repeatU = nextU, repeatV = nextV)
    }

    private fun scaleRepeat(current: Float, ratio: Float): Float {
        if (!current.isFinite() || !ratio.isFinite()) return current
        val scaled = current * ratio
        val sign = if (scaled < 0f) -1f else 1f
        val mag = abs(scaled).coerceIn(MIN_TEXTURE_REPEAT, MAX_TEXTURE_REPEAT)
        return sign * mag
    }

    private fun safeScaleRatio(previous: Float, next: Float): Float {
        if (!previous.isFinite() || !next.isFinite()) return 1f
        val denom = abs(previous)
        if (denom < MIN_SCALE_DENOMINATOR) return 1f
        val num = abs(next)
        if (num < MIN_SCALE_DENOMINATOR) return 1f
        return num / denom
    }

    /**
     * Extracts deterministic world-space snap targets from a prim's [mesh] (typically from
     * [PrimVolume.build]) transformed by [position], [rotation], and [scale].
     *
     * Degenerate zero-area triangles are skipped when computing face centers and normals. When
     * [mesh] is null, empty, or produces no non-degenerate geometry targets, falls back to
     * [WorldAabb] corners, edge midpoints, and face centers/normals computed from [position],
     * [rotation], and [scale].
     */
    fun extractPrimSnapTargets(
        mesh: PrimMesh?,
        position: Vec3,
        rotation: Quat,
        scale: Vec3,
        enabledKinds: Set<GeometrySnapKind> = ALL_GEOMETRY_SNAP_KINDS,
        sourceLocalId: Long = 0L,
        customLocalPivots: List<Vec3> = emptyList(),
        customWorldPivots: List<Vec3> = emptyList(),
    ): List<GeometrySnapTarget> {
        if (enabledKinds.isEmpty()) return emptyList()
        val normRot = rotation.normalized()
        val out = ArrayList<GeometrySnapTarget>()
        val geometryKinds = enabledKinds - GeometrySnapKind.PIVOT

        var extractedMeshGeometry = false
        if (mesh != null && mesh.faces.isNotEmpty() && geometryKinds.isNotEmpty()) {
            val meshTargets = extractMeshGeometryTargets(
                mesh = mesh,
                position = position,
                rotation = normRot,
                scale = scale,
                enabledKinds = geometryKinds,
                sourceLocalId = sourceLocalId,
            )
            if (meshTargets.isNotEmpty()) {
                val _ = out.addAll(meshTargets)
                extractedMeshGeometry = true
            }
        }

        if (!extractedMeshGeometry && geometryKinds.isNotEmpty()) {
            val aabb = PrimAlignSolver.computePrimWorldAabb(position, normRot, scale)
            val _ = out.addAll(
                extractAabbSnapTargets(
                    bounds = aabb,
                    enabledKinds = geometryKinds,
                    sourceLocalId = sourceLocalId,
                ),
            )
        }

        if (GeometrySnapKind.PIVOT in enabledKinds) {
            val pivotKeys = HashSet<QuantizedVec3>()
            if (customLocalPivots.isEmpty() && customWorldPivots.isEmpty()) {
                if (isFiniteVec3(position)) {
                    out += GeometrySnapTarget(
                        kind = GeometrySnapKind.PIVOT,
                        position = cleanZeroVec3(position),
                        normal = null,
                        sourceLocalId = sourceLocalId,
                        faceIndex = -1,
                    )
                }
            } else {
                for (localPivot in customLocalPivots) {
                    if (!isFiniteVec3(localPivot)) continue
                    val worldPivot = cleanZeroVec3(position + normRot.rotate(localPivot))
                    if (isFiniteVec3(worldPivot) && pivotKeys.add(quantizeVec3(worldPivot))) {
                        out += GeometrySnapTarget(
                            kind = GeometrySnapKind.PIVOT,
                            position = worldPivot,
                            normal = null,
                            sourceLocalId = sourceLocalId,
                            faceIndex = -1,
                        )
                    }
                }
                for (worldPivot in customWorldPivots) {
                    if (!isFiniteVec3(worldPivot)) continue
                    val cleaned = cleanZeroVec3(worldPivot)
                    if (pivotKeys.add(quantizeVec3(cleaned))) {
                        out += GeometrySnapTarget(
                            kind = GeometrySnapKind.PIVOT,
                            position = cleaned,
                            normal = null,
                            sourceLocalId = sourceLocalId,
                            faceIndex = -1,
                        )
                    }
                }
            }
        }

        return sortSnapTargets(out)
    }

    /**
     * Extracts deterministic world-space snap targets (8 corners, 12 edge midpoints, 6 face
     * centers/normals, and AABB center pivot) from [bounds].
     */
    fun extractAabbSnapTargets(
        bounds: WorldAabb,
        enabledKinds: Set<GeometrySnapKind> = ALL_GEOMETRY_SNAP_KINDS,
        sourceLocalId: Long = 0L,
    ): List<GeometrySnapTarget> {
        if (enabledKinds.isEmpty()) return emptyList()
        if (!isFiniteVec3(bounds.min) || !isFiniteVec3(bounds.max)) return emptyList()
        val out = ArrayList<GeometrySnapTarget>()
        val corners = arrayOf(
            Vec3(bounds.min.x, bounds.min.y, bounds.min.z),
            Vec3(bounds.max.x, bounds.min.y, bounds.min.z),
            Vec3(bounds.min.x, bounds.max.y, bounds.min.z),
            Vec3(bounds.max.x, bounds.max.y, bounds.min.z),
            Vec3(bounds.min.x, bounds.min.y, bounds.max.z),
            Vec3(bounds.max.x, bounds.min.y, bounds.max.z),
            Vec3(bounds.min.x, bounds.max.y, bounds.max.z),
            Vec3(bounds.max.x, bounds.max.y, bounds.max.z),
        )

        if (GeometrySnapKind.VERTEX in enabledKinds) {
            val seen = HashSet<QuantizedVec3>()
            for (c in corners) {
                val cleaned = cleanZeroVec3(c)
                if (seen.add(quantizeVec3(cleaned))) {
                    out += GeometrySnapTarget(
                        kind = GeometrySnapKind.VERTEX,
                        position = cleaned,
                        normal = null,
                        sourceLocalId = sourceLocalId,
                        faceIndex = -1,
                    )
                }
            }
        }

        if (GeometrySnapKind.EDGE_MIDPOINT in enabledKinds) {
            val edgePairs = arrayOf(
                0 to 1,
                2 to 3,
                4 to 5,
                6 to 7,
                0 to 2,
                1 to 3,
                4 to 6,
                5 to 7,
                0 to 4,
                1 to 5,
                2 to 6,
                3 to 7,
            )
            val seen = HashSet<QuantizedVec3>()
            for ((i, j) in edgePairs) {
                val a = corners[i]
                val b = corners[j]
                val diff = b - a
                if (diff.dot(diff) <= DEGENERATE_EDGE_LEN_SQ_EPSILON) continue
                val mid = cleanZeroVec3((a + b) * 0.5f)
                if (seen.add(quantizeVec3(mid))) {
                    out += GeometrySnapTarget(
                        kind = GeometrySnapKind.EDGE_MIDPOINT,
                        position = mid,
                        normal = null,
                        sourceLocalId = sourceLocalId,
                        faceIndex = -1,
                    )
                }
            }
        }

        if (GeometrySnapKind.FACE_CENTER in enabledKinds || GeometrySnapKind.FACE_NORMAL in enabledKinds) {
            val cx = (bounds.min.x + bounds.max.x) * 0.5f
            val cy = (bounds.min.y + bounds.max.y) * 0.5f
            val cz = (bounds.min.z + bounds.max.z) * 0.5f
            val faces = listOf(
                Triple(0, Vec3(cx, cy, bounds.max.z), Vec3(0f, 0f, 1f)),
                Triple(1, Vec3(cx, bounds.max.y, cz), Vec3(0f, 1f, 0f)),
                Triple(2, Vec3(bounds.max.x, cy, cz), Vec3(1f, 0f, 0f)),
                Triple(3, Vec3(cx, bounds.min.y, cz), Vec3(0f, -1f, 0f)),
                Triple(4, Vec3(bounds.min.x, cy, cz), Vec3(-1f, 0f, 0f)),
                Triple(5, Vec3(cx, cy, bounds.min.z), Vec3(0f, 0f, -1f)),
            )
            for ((faceIdx, center, normal) in faces) {
                val cleanedCenter = cleanZeroVec3(center)
                if (GeometrySnapKind.FACE_CENTER in enabledKinds) {
                    out += GeometrySnapTarget(
                        kind = GeometrySnapKind.FACE_CENTER,
                        position = cleanedCenter,
                        normal = normal,
                        sourceLocalId = sourceLocalId,
                        faceIndex = faceIdx,
                    )
                }
                if (GeometrySnapKind.FACE_NORMAL in enabledKinds) {
                    out += GeometrySnapTarget(
                        kind = GeometrySnapKind.FACE_NORMAL,
                        position = cleanedCenter,
                        normal = normal,
                        sourceLocalId = sourceLocalId,
                        faceIndex = faceIdx,
                    )
                }
            }
        }

        if (GeometrySnapKind.PIVOT in enabledKinds) {
            val center = cleanZeroVec3((bounds.min + bounds.max) * 0.5f)
            out += GeometrySnapTarget(
                kind = GeometrySnapKind.PIVOT,
                position = center,
                normal = null,
                sourceLocalId = sourceLocalId,
                faceIndex = -1,
            )
        }

        return sortSnapTargets(out)
    }

    /**
     * Finds the nearest [GeometrySnapTarget] in [candidates] within [snapRadius] meters of
     * [queryPoint], using deterministic tie-breaking by [GeometrySnapKind] ordinal, world
     * coordinates `(x, y, z)`, [GeometrySnapTarget.sourceLocalId], and
     * [GeometrySnapTarget.faceIndex].
     */
    fun findNearestSnapTarget(
        queryPoint: Vec3,
        candidates: List<GeometrySnapTarget>,
        snapRadius: Float = DEFAULT_GEOMETRY_SNAP_RADIUS_METERS,
        allowedKinds: Set<GeometrySnapKind> = ALL_GEOMETRY_SNAP_KINDS,
    ): GeometrySnapMatch? {
        if (!isFiniteVec3(queryPoint) || !snapRadius.isFinite() || snapRadius < 0f || allowedKinds.isEmpty()) {
            return null
        }
        var bestTarget: GeometrySnapTarget? = null
        var bestDistance = Float.POSITIVE_INFINITY
        for (candidate in candidates) {
            if (candidate.kind !in allowedKinds) continue
            if (!isFiniteVec3(candidate.position)) continue
            val dist = (candidate.position - queryPoint).length()
            if (!dist.isFinite() || dist > snapRadius) continue
            val currentBest = bestTarget
            if (currentBest == null) {
                bestTarget = candidate
                bestDistance = dist
            } else if (dist < bestDistance - SNAP_DISTANCE_TIE_EPSILON) {
                bestTarget = candidate
                bestDistance = dist
            } else if (abs(dist - bestDistance) <= SNAP_DISTANCE_TIE_EPSILON &&
                compareSnapTargets(candidate, currentBest) < 0
            ) {
                bestTarget = candidate
                bestDistance = dist
            }
        }
        return bestTarget?.let { GeometrySnapMatch(target = it, distance = bestDistance) }
    }

    /** Snaps [worldPosition] to the nearest matching target in [candidates] within [snapRadius]. */
    fun snapPositionToTargets(
        worldPosition: Vec3,
        candidates: List<GeometrySnapTarget>,
        snapRadius: Float = DEFAULT_GEOMETRY_SNAP_RADIUS_METERS,
        allowedKinds: Set<GeometrySnapKind> = ALL_GEOMETRY_SNAP_KINDS,
    ): Vec3 = findNearestSnapTarget(worldPosition, candidates, snapRadius, allowedKinds)?.target?.position ?: worldPosition

    /** Returns a deterministically sorted copy of [targets]. */
    fun sortSnapTargets(targets: List<GeometrySnapTarget>): List<GeometrySnapTarget> = targets.sortedWith(::compareSnapTargets)

    internal fun compareSnapTargets(a: GeometrySnapTarget, b: GeometrySnapTarget): Int {
        val kindCmp = a.kind.ordinal.compareTo(b.kind.ordinal)
        if (kindCmp != 0) return kindCmp
        val xCmp = cleanZero(a.position.x).compareTo(cleanZero(b.position.x))
        if (xCmp != 0) return xCmp
        val yCmp = cleanZero(a.position.y).compareTo(cleanZero(b.position.y))
        if (yCmp != 0) return yCmp
        val zCmp = cleanZero(a.position.z).compareTo(cleanZero(b.position.z))
        if (zCmp != 0) return zCmp
        val idCmp = a.sourceLocalId.compareTo(b.sourceLocalId)
        if (idCmp != 0) return idCmp
        val faceCmp = a.faceIndex.compareTo(b.faceIndex)
        if (faceCmp != 0) return faceCmp
        val na = a.normal
        val nb = b.normal
        if (na == null && nb == null) return 0
        if (na == null) return 1
        if (nb == null) return -1
        val nxCmp = cleanZero(na.x).compareTo(cleanZero(nb.x))
        if (nxCmp != 0) return nxCmp
        val nyCmp = cleanZero(na.y).compareTo(cleanZero(nb.y))
        if (nyCmp != 0) return nyCmp
        return cleanZero(na.z).compareTo(cleanZero(nb.z))
    }

    private data class QuantizedVec3(val x: Long, val y: Long, val z: Long) : Comparable<QuantizedVec3> {
        override fun compareTo(other: QuantizedVec3): Int {
            val xc = x.compareTo(other.x)
            if (xc != 0) return xc
            val yc = y.compareTo(other.y)
            if (yc != 0) return yc
            return z.compareTo(other.z)
        }
    }

    private data class EdgeKey(val a: QuantizedVec3, val b: QuantizedVec3)

    private fun extractMeshGeometryTargets(
        mesh: PrimMesh,
        position: Vec3,
        rotation: Quat,
        scale: Vec3,
        enabledKinds: Set<GeometrySnapKind>,
        sourceLocalId: Long,
    ): List<GeometrySnapTarget> {
        val out = ArrayList<GeometrySnapTarget>()
        val seenVertices = HashSet<QuantizedVec3>()
        val seenEdges = HashSet<EdgeKey>()
        val seenEdgeMidpoints = HashSet<QuantizedVec3>()

        for (face in mesh.faces) {
            val vertCount = face.vertexCount
            if (vertCount <= 0) continue
            val worldVerts = Array(vertCount) { i ->
                val lx = face.positions[i * 3] * scale.x
                val ly = face.positions[i * 3 + 1] * scale.y
                val lz = face.positions[i * 3 + 2] * scale.z
                cleanZeroVec3(position + rotation.rotate(Vec3(lx, ly, lz)))
            }

            if (GeometrySnapKind.VERTEX in enabledKinds) {
                for (w in worldVerts) {
                    if (!isFiniteVec3(w)) continue
                    if (seenVertices.add(quantizeVec3(w))) {
                        out += GeometrySnapTarget(
                            kind = GeometrySnapKind.VERTEX,
                            position = w,
                            normal = null,
                            sourceLocalId = sourceLocalId,
                            faceIndex = -1,
                        )
                    }
                }
            }

            val idx = if (face.indices.isNotEmpty()) face.indices else IntArray(vertCount) { it }
            var areaSum = 0.0
            var cxSum = 0.0
            var cySum = 0.0
            var czSum = 0.0
            var nxSum = 0.0
            var nySum = 0.0
            var nzSum = 0.0

            var t = 0
            while (t + 2 < idx.size) {
                val ia = idx[t]
                val ib = idx[t + 1]
                val ic = idx[t + 2]
                t += 3
                if (ia !in 0 until vertCount || ib !in 0 until vertCount || ic !in 0 until vertCount) continue
                val wa = worldVerts[ia]
                val wb = worldVerts[ib]
                val wc = worldVerts[ic]
                if (!isFiniteVec3(wa) || !isFiniteVec3(wb) || !isFiniteVec3(wc)) continue

                val ab = wb - wa
                val ac = wc - wa
                val cross = ab.cross(ac)
                val twiceArea = cross.length()
                if (!twiceArea.isFinite() || twiceArea <= DEGENERATE_TRIANGLE_AREA_EPSILON) continue

                if (GeometrySnapKind.EDGE_MIDPOINT in enabledKinds) {
                    recordEdgeMidpoint(wa, wb, seenEdges, seenEdgeMidpoints, sourceLocalId, out)
                    recordEdgeMidpoint(wb, wc, seenEdges, seenEdgeMidpoints, sourceLocalId, out)
                    recordEdgeMidpoint(wc, wa, seenEdges, seenEdgeMidpoints, sourceLocalId, out)
                }

                if (GeometrySnapKind.FACE_CENTER in enabledKinds || GeometrySnapKind.FACE_NORMAL in enabledKinds) {
                    val weight = twiceArea.toDouble()
                    areaSum += weight
                    cxSum += ((wa.x.toDouble() + wb.x.toDouble() + wc.x.toDouble()) / 3.0) * weight
                    cySum += ((wa.y.toDouble() + wb.y.toDouble() + wc.y.toDouble()) / 3.0) * weight
                    czSum += ((wa.z.toDouble() + wb.z.toDouble() + wc.z.toDouble()) / 3.0) * weight
                    nxSum += cross.x.toDouble()
                    nySum += cross.y.toDouble()
                    nzSum += cross.z.toDouble()
                }
            }

            if (areaSum > DEGENERATE_TRIANGLE_AREA_EPSILON.toDouble()) {
                val center = cleanZeroVec3(
                    Vec3(
                        x = (cxSum / areaSum).toFloat(),
                        y = (cySum / areaSum).toFloat(),
                        z = (czSum / areaSum).toFloat(),
                    ),
                )
                val nLen = sqrt(nxSum * nxSum + nySum * nySum + nzSum * nzSum)
                val normal = if (nLen > DEGENERATE_TRIANGLE_AREA_EPSILON.toDouble() && nLen.isFinite()) {
                    cleanZeroVec3(
                        Vec3(
                            x = (nxSum / nLen).toFloat(),
                            y = (nySum / nLen).toFloat(),
                            z = (nzSum / nLen).toFloat(),
                        ),
                    )
                } else {
                    null
                }
                if (isFiniteVec3(center)) {
                    if (GeometrySnapKind.FACE_CENTER in enabledKinds) {
                        out += GeometrySnapTarget(
                            kind = GeometrySnapKind.FACE_CENTER,
                            position = center,
                            normal = normal,
                            sourceLocalId = sourceLocalId,
                            faceIndex = face.faceIndex,
                        )
                    }
                    if (normal != null && GeometrySnapKind.FACE_NORMAL in enabledKinds) {
                        out += GeometrySnapTarget(
                            kind = GeometrySnapKind.FACE_NORMAL,
                            position = center,
                            normal = normal,
                            sourceLocalId = sourceLocalId,
                            faceIndex = face.faceIndex,
                        )
                    }
                }
            }
        }
        return out
    }

    private fun recordEdgeMidpoint(
        a: Vec3,
        b: Vec3,
        seenEdges: MutableSet<EdgeKey>,
        seenMidpoints: MutableSet<QuantizedVec3>,
        sourceLocalId: Long,
        out: MutableList<GeometrySnapTarget>,
    ) {
        val diff = b - a
        if (diff.dot(diff) <= DEGENERATE_EDGE_LEN_SQ_EPSILON) return
        val qa = quantizeVec3(a)
        val qb = quantizeVec3(b)
        val key = if (qa <= qb) EdgeKey(qa, qb) else EdgeKey(qb, qa)
        if (!seenEdges.add(key)) return
        val mid = cleanZeroVec3((a + b) * 0.5f)
        if (seenMidpoints.add(quantizeVec3(mid))) {
            out += GeometrySnapTarget(
                kind = GeometrySnapKind.EDGE_MIDPOINT,
                position = mid,
                normal = null,
                sourceLocalId = sourceLocalId,
                faceIndex = -1,
            )
        }
    }

    private fun quantizeVec3(v: Vec3): QuantizedVec3 = QuantizedVec3(
        x = (cleanZero(v.x).toDouble() * SNAP_DEDUP_QUANTUM).roundToLong(),
        y = (cleanZero(v.y).toDouble() * SNAP_DEDUP_QUANTUM).roundToLong(),
        z = (cleanZero(v.z).toDouble() * SNAP_DEDUP_QUANTUM).roundToLong(),
    )

    private fun isFiniteVec3(v: Vec3): Boolean = v.x.isFinite() && v.y.isFinite() && v.z.isFinite()

    private fun cleanZero(v: Float): Float = if (v == 0f) 0f else v

    private fun cleanZeroVec3(v: Vec3): Vec3 = Vec3(cleanZero(v.x), cleanZero(v.y), cleanZero(v.z))
}
