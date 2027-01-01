package app.linkpoint.core.scene

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import java.util.UUID
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** 2D point in meters on the Second Life XY ground plane (X = East, Y = North). */
data class FloorplanPoint(
    val x: Float,
    val y: Float,
) {
    fun distanceTo(other: FloorplanPoint): Float = hypot(other.x - x, other.y - y)
}

/** Supported architectural wall opening kinds in the 2D floorplan editor. */
enum class FloorplanOpeningKind {
    DOORWAY,
    WINDOW,
}

/**
 * Doorway or window opening cut into a [FloorplanWallSegment].
 *
 * [offsetMeters] is the center distance in meters from the wall's start point along the wall axis.
 */
data class FloorplanOpening(
    val id: String,
    val kind: FloorplanOpeningKind,
    val offsetMeters: Float,
    val widthMeters: Float = defaultWidthMeters(kind),
    val sillHeightMeters: Float = defaultSillHeightMeters(kind),
    val heightMeters: Float = defaultHeightMeters(kind),
) {
    companion object {
        const val DEFAULT_DOOR_WIDTH_METERS: Float = 1.2f
        const val DEFAULT_DOOR_HEIGHT_METERS: Float = 2.2f
        const val DEFAULT_WINDOW_WIDTH_METERS: Float = 1.4f
        const val DEFAULT_WINDOW_SILL_METERS: Float = 0.9f
        const val DEFAULT_WINDOW_HEIGHT_METERS: Float = 1.2f

        fun defaultWidthMeters(kind: FloorplanOpeningKind): Float = when (kind) {
            FloorplanOpeningKind.DOORWAY -> DEFAULT_DOOR_WIDTH_METERS
            FloorplanOpeningKind.WINDOW -> DEFAULT_WINDOW_WIDTH_METERS
        }

        fun defaultSillHeightMeters(kind: FloorplanOpeningKind): Float = when (kind) {
            FloorplanOpeningKind.DOORWAY -> 0f
            FloorplanOpeningKind.WINDOW -> DEFAULT_WINDOW_SILL_METERS
        }

        fun defaultHeightMeters(kind: FloorplanOpeningKind): Float = when (kind) {
            FloorplanOpeningKind.DOORWAY -> DEFAULT_DOOR_HEIGHT_METERS
            FloorplanOpeningKind.WINDOW -> DEFAULT_WINDOW_HEIGHT_METERS
        }
    }
}

/** One straight 2D wall segment between [start] and [end], with optional openings and overrides. */
data class FloorplanWallSegment(
    val id: String,
    val start: FloorplanPoint,
    val end: FloorplanPoint,
    val heightMeters: Float? = null,
    val thicknessMeters: Float? = null,
    val openings: List<FloorplanOpening> = emptyList(),
) {
    val lengthMeters: Float
        get() = start.distanceTo(end)
}

/** Optional floor and ceiling slab settings for a compiled floorplan. */
data class FloorplanSlabOptions(
    val includeFloor: Boolean = true,
    val includeCeiling: Boolean = false,
    val slabThicknessMeters: Float = DEFAULT_SLAB_THICKNESS_METERS,
) {
    companion object {
        const val DEFAULT_SLAB_THICKNESS_METERS: Float = 0.2f
        const val MIN_SLAB_THICKNESS_METERS: Float = 0.05f
        const val MAX_SLAB_THICKNESS_METERS: Float = 2.0f
    }
}

/** How compiled prims are grouped into Second Life linksets. */
enum class FloorplanLinkMode {
    /** Link all prims under a single root prim; preflight warns/blocks if >255 prims or >54m span. */
    SINGLE_LINKSET,

    /** Automatically partition large builds into compliant linksets (<=255 prims, <=54m span). */
    AUTO_PARTITION_LINKSETS,
}

/** Complete 2D architectural floorplan document compiled into a [PrimforgeProject]. */
data class FloorplanDocument(
    val name: String = DEFAULT_NAME,
    val walls: List<FloorplanWallSegment> = emptyList(),
    val defaultWallHeightMeters: Float = DEFAULT_WALL_HEIGHT_METERS,
    val defaultWallThicknessMeters: Float = DEFAULT_WALL_THICKNESS_METERS,
    val slabs: FloorplanSlabOptions = FloorplanSlabOptions(),
    val linkMode: FloorplanLinkMode = FloorplanLinkMode.SINGLE_LINKSET,
) {
    companion object {
        const val DEFAULT_NAME: String = "Floorplan"
        const val DEFAULT_WALL_HEIGHT_METERS: Float = 3.2f
        const val DEFAULT_WALL_THICKNESS_METERS: Float = 0.25f
        const val MIN_WALL_HEIGHT_METERS: Float = 0.5f
        const val MAX_WALL_HEIGHT_METERS: Float = 64.0f
        const val MIN_WALL_THICKNESS_METERS: Float = 0.05f
        const val MAX_WALL_THICKNESS_METERS: Float = 4.0f
    }
}

/** Deterministic compilation output containing the packaged [PrimforgeProject] and budget diagnostics. */
data class FloorplanCompilationResult(
    val project: PrimforgeProject,
    val prims: List<LocalScenePrim>,
    val wallPrimCount: Int,
    val openingTrimPrimCount: Int,
    val slabPrimCount: Int,
    val linksetCount: Int,
    val maxSpanMeters: Float,
    val exceedsSingleLinksetPrims: Boolean,
    val exceedsSingleLinksetSpan: Boolean,
    val boundingWidthMeters: Float,
    val boundingDepthMeters: Float,
    val advisoryLandImpact: AdvisoryLandImpactEstimate,
) {
    val totalPrimCount: Int get() = prims.size
    val requiresMultipleLinksets: Boolean get() = exceedsSingleLinksetPrims || exceedsSingleLinksetSpan

    /** Delegates preflight validation directly to [evaluateStudioProjectPreflight]. */
    fun evaluatePreflight(
        connectionState: ConnectionState,
        parcel: ParcelInfo?,
        selfId: UUID?,
        activeGroupId: UUID?,
        groups: List<GroupInfo>,
        rlvaAllowsRez: Boolean,
        rlvaAllowsEdit: Boolean,
        anchorAvailable: Boolean,
        targetParcelBudget: Int? = null,
        isGodlike: Boolean = false,
        hasModifyMaterialParamsCapability: Boolean = true,
        hasRenderMaterialsCapability: Boolean = true,
        hasObjectMediaCapability: Boolean = true,
    ): StudioPlanPreflightResult = evaluateStudioProjectPreflight(
        connectionState = connectionState,
        parcel = parcel,
        selfId = selfId,
        activeGroupId = activeGroupId,
        groups = groups,
        rlvaAllowsRez = rlvaAllowsRez,
        project = project,
        requiredNewPrims = prims.size,
        isGodlike = isGodlike,
        targetParcelBudget = targetParcelBudget,
        anchorAvailable = anchorAvailable,
        hasModifyMaterialParamsCapability = hasModifyMaterialParamsCapability,
        hasRenderMaterialsCapability = hasRenderMaterialsCapability,
        hasObjectMediaCapability = hasObjectMediaCapability,
        rlvaAllowsEdit = rlvaAllowsEdit,
    )
}

/**
 * Pure-JVM deterministic compiler that converts a 2D [FloorplanDocument] into overlap-trimmed
 * [LocalScenePrim] box primitives packaged as a [PrimforgeProject] compatible with
 * [app.linkpoint.core.sim.PrimforgeProjectCodec], [evaluateStudioProjectPreflight], and
 * [StudioPlanRezCoordinator].
 */
object FloorplanCompiler {
    const val MIN_PRIM_DIM_METERS: Float = 0.01f
    const val MAX_PRIM_DIM_METERS: Float = 64.0f
    private const val ENDPOINT_EPSILON: Float = 0.01f
    private const val COLLINEAR_SIN_EPSILON: Float = 0.05f
    private const val MAX_MITER_MULTIPLIER: Float = 1.5f

    private data class WorldBoxSpec(
        val name: String,
        val center: Vec3,
        val scale: Vec3,
        val rotation: Quat,
        val color: FloatArray,
        val category: PrimCategory,
    )

    private enum class PrimCategory {
        WALL,
        OPENING_TRIM,
        SLAB,
    }

    private data class WallGeometry(
        val index: Int,
        val segment: FloorplanWallSegment,
        val dx: Float,
        val dy: Float,
        val rawLength: Float,
        val dirX: Float,
        val dirY: Float,
        val angleRad: Float,
        val height: Float,
        val thickness: Float,
    )

    private data class ClampedOpening(
        val id: String,
        val kind: FloorplanOpeningKind,
        val startAlong: Float,
        val endAlong: Float,
        val bottomZ: Float,
        val topZ: Float,
    )

    /** Compiles [document] into a deterministic [PrimforgeProject] and preflight diagnostics. */
    fun compile(
        document: FloorplanDocument,
        projectId: String? = null,
        timestampUtc: String = "1970-01-01T00:00:00Z",
    ): FloorplanCompilationResult {
        val cleanName = document.name.trim().ifEmpty { FloorplanDocument.DEFAULT_NAME }
        val defaultHeight = sanitizeDim(
            document.defaultWallHeightMeters,
            FloorplanDocument.MIN_WALL_HEIGHT_METERS,
            FloorplanDocument.MAX_WALL_HEIGHT_METERS,
            FloorplanDocument.DEFAULT_WALL_HEIGHT_METERS,
        )
        val defaultThickness = sanitizeDim(
            document.defaultWallThicknessMeters,
            FloorplanDocument.MIN_WALL_THICKNESS_METERS,
            FloorplanDocument.MAX_WALL_THICKNESS_METERS,
            FloorplanDocument.DEFAULT_WALL_THICKNESS_METERS,
        )
        val slabThickness = sanitizeDim(
            document.slabs.slabThicknessMeters,
            FloorplanSlabOptions.MIN_SLAB_THICKNESS_METERS,
            FloorplanSlabOptions.MAX_SLAB_THICKNESS_METERS,
            FloorplanSlabOptions.DEFAULT_SLAB_THICKNESS_METERS,
        )

        val validWalls = ArrayList<WallGeometry>(document.walls.size)
        for ((index, wall) in document.walls.withIndex()) {
            val dx = wall.end.x - wall.start.x
            val dy = wall.end.y - wall.start.y
            val len = hypot(dx, dy)
            if (!len.isFinite() || len < MIN_PRIM_DIM_METERS) continue
            val height = sanitizeDim(
                wall.heightMeters ?: defaultHeight,
                FloorplanDocument.MIN_WALL_HEIGHT_METERS,
                FloorplanDocument.MAX_WALL_HEIGHT_METERS,
                defaultHeight,
            )
            val thickness = sanitizeDim(
                wall.thicknessMeters ?: defaultThickness,
                FloorplanDocument.MIN_WALL_THICKNESS_METERS,
                FloorplanDocument.MAX_WALL_THICKNESS_METERS,
                defaultThickness,
            )
            val _ = validWalls.add(
                WallGeometry(
                    index = index,
                    segment = wall,
                    dx = dx,
                    dy = dy,
                    rawLength = len,
                    dirX = dx / len,
                    dirY = dy / len,
                    angleRad = atan2(dy, dx),
                    height = height,
                    thickness = thickness,
                ),
            )
        }

        if (validWalls.isEmpty()) {
            val resolvedProjectId = projectId ?: deterministicProjectId(cleanName, emptyList())
            val emptyProject = PrimforgeProject(
                manifest = PfsManifest(
                    createdAtUtc = timestampUtc,
                    updatedAtUtc = timestampUtc,
                    projectId = resolvedProjectId,
                    projectName = cleanName,
                ),
                regionName = cleanName,
                prims = emptyList(),
            )
            return FloorplanCompilationResult(
                project = emptyProject,
                prims = emptyList(),
                wallPrimCount = 0,
                openingTrimPrimCount = 0,
                slabPrimCount = 0,
                linksetCount = 0,
                maxSpanMeters = 0f,
                exceedsSingleLinksetPrims = false,
                exceedsSingleLinksetSpan = false,
                boundingWidthMeters = 0f,
                boundingDepthMeters = 0f,
                advisoryLandImpact = AdvisoryLandImpactEstimate.EMPTY,
            )
        }

        // Compute outer 2D bounds across all walls (expanded by half-thickness) for centering and slabs.
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxWallHeight = 0f
        for (wall in validWalls) {
            val halfT = wall.thickness * 0.5f
            minX = min(minX, min(wall.segment.start.x, wall.segment.end.x) - halfT)
            maxX = max(maxX, max(wall.segment.start.x, wall.segment.end.x) + halfT)
            minY = min(minY, min(wall.segment.start.y, wall.segment.end.y) - halfT)
            maxY = max(maxY, max(wall.segment.start.y, wall.segment.end.y) + halfT)
            maxWallHeight = max(maxWallHeight, wall.height)
        }
        val centerX = (minX + maxX) * 0.5f
        val centerY = (minY + maxY) * 0.5f
        val boundingWidth = (maxX - minX).coerceAtLeast(MIN_PRIM_DIM_METERS)
        val boundingDepth = (maxY - minY).coerceAtLeast(MIN_PRIM_DIM_METERS)

        val baseZ = if (document.slabs.includeFloor) slabThickness else 0f
        val worldBoxes = ArrayList<WorldBoxSpec>()

        // 1. Optional floor slab (placed first so it becomes a natural centered root prim when present).
        if (document.slabs.includeFloor) {
            appendTiledSlabs(
                out = worldBoxes,
                namePrefix = "Floor Slab",
                minX = minX - centerX,
                maxX = maxX - centerX,
                minY = minY - centerY,
                maxY = maxY - centerY,
                centerZ = slabThickness * 0.5f,
                thicknessZ = slabThickness,
                color = FLOOR_SLAB_COLOR,
            )
        }

        // 2. Wall segments with overlap-trimmed corners and opening splits.
        for ((wallOrd, wall) in validWalls.withIndex()) {
            val startAdj = computeEndpointAdjustment(wall = wall, isStart = true, allWalls = validWalls)
            val endAdj = computeEndpointAdjustment(wall = wall, isStart = false, allWalls = validWalls)
            // Start moves by -startAdj along wall direction (positive startAdj extends outward, negative trims inward).
            // End moves by +endAdj along wall direction.
            val trimmedStartDist = -startAdj
            val trimmedEndDist = wall.rawLength + endAdj
            val effectiveLength = trimmedEndDist - trimmedStartDist
            if (effectiveLength < MIN_PRIM_DIM_METERS) continue

            val rot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), wall.angleRad)
            val clampedOpenings = resolveWallOpenings(
                wall = wall,
                trimmedStartDist = trimmedStartDist,
                trimmedEndDist = trimmedEndDist,
            )
            val wallLabel = "Wall ${wallOrd + 1}"

            var cursor = trimmedStartDist
            for ((openOrd, opening) in clampedOpenings.withIndex()) {
                val jambLen = opening.startAlong - cursor
                if (jambLen >= MIN_PRIM_DIM_METERS) {
                    appendSubdividedWallSpan(
                        out = worldBoxes,
                        namePrefix = "$wallLabel Jamb",
                        wall = wall,
                        centerX = centerX,
                        centerY = centerY,
                        spanStart = cursor,
                        spanEnd = opening.startAlong,
                        bottomZ = baseZ,
                        topZ = baseZ + wall.height,
                        rotation = rot,
                        color = WALL_COLOR,
                        category = PrimCategory.WALL,
                    )
                }

                val openLabel = when (opening.kind) {
                    FloorplanOpeningKind.DOORWAY -> "$wallLabel Door ${openOrd + 1}"
                    FloorplanOpeningKind.WINDOW -> "$wallLabel Window ${openOrd + 1}"
                }

                // Lintel above the opening.
                val lintelHeight = wall.height - opening.topZ
                if (lintelHeight >= MIN_PRIM_DIM_METERS) {
                    appendSubdividedWallSpan(
                        out = worldBoxes,
                        namePrefix = "$openLabel Lintel",
                        wall = wall,
                        centerX = centerX,
                        centerY = centerY,
                        spanStart = opening.startAlong,
                        spanEnd = opening.endAlong,
                        bottomZ = baseZ + opening.topZ,
                        topZ = baseZ + wall.height,
                        rotation = rot,
                        color = TRIM_COLOR,
                        category = PrimCategory.OPENING_TRIM,
                    )
                }

                // Sill below window openings (doorways have bottomZ == 0).
                if (opening.bottomZ >= MIN_PRIM_DIM_METERS) {
                    appendSubdividedWallSpan(
                        out = worldBoxes,
                        namePrefix = "$openLabel Sill",
                        wall = wall,
                        centerX = centerX,
                        centerY = centerY,
                        spanStart = opening.startAlong,
                        spanEnd = opening.endAlong,
                        bottomZ = baseZ,
                        topZ = baseZ + opening.bottomZ,
                        rotation = rot,
                        color = TRIM_COLOR,
                        category = PrimCategory.OPENING_TRIM,
                    )
                }

                cursor = opening.endAlong
            }

            // Trailing wall segment (or full wall if there were no openings).
            val trailingLen = trimmedEndDist - cursor
            if (trailingLen >= MIN_PRIM_DIM_METERS) {
                val suffix = if (clampedOpenings.isEmpty()) wallLabel else "$wallLabel Jamb"
                appendSubdividedWallSpan(
                    out = worldBoxes,
                    namePrefix = suffix,
                    wall = wall,
                    centerX = centerX,
                    centerY = centerY,
                    spanStart = cursor,
                    spanEnd = trimmedEndDist,
                    bottomZ = baseZ,
                    topZ = baseZ + wall.height,
                    rotation = rot,
                    color = WALL_COLOR,
                    category = PrimCategory.WALL,
                )
            }
        }

        // 3. Optional ceiling slab flush on top of the tallest wall.
        if (document.slabs.includeCeiling) {
            appendTiledSlabs(
                out = worldBoxes,
                namePrefix = "Ceiling Slab",
                minX = minX - centerX,
                maxX = maxX - centerX,
                minY = minY - centerY,
                maxY = maxY - centerY,
                centerZ = baseZ + maxWallHeight + slabThickness * 0.5f,
                thicknessZ = slabThickness,
                color = CEILING_SLAB_COLOR,
            )
        }

        val allWorldPositions = worldBoxes.map { it.center }
        val overallSpan = LinksetRules.maxLinkDistanceMeters(allWorldPositions)
        val exceedsSinglePrims = worldBoxes.size > LinksetRules.MAX_LINKSET_PRIMS
        val exceedsSingleSpan = !overallSpan.isFinite() || overallSpan > LinksetRules.MAX_LINK_DISTANCE_METERS

        val compiledPrims = buildLinkedLocalScenePrims(
            worldBoxes = worldBoxes,
            linkMode = document.linkMode,
        )
        val linksetCount = LinksetRules.groupProjectPrimsByLinksetRoot(compiledPrims).size

        val resolvedProjectId = projectId ?: deterministicProjectId(cleanName, compiledPrims)
        val project = PrimforgeProject(
            manifest = PfsManifest(
                createdAtUtc = timestampUtc,
                updatedAtUtc = timestampUtc,
                projectId = resolvedProjectId,
                projectName = cleanName,
            ),
            regionName = cleanName,
            prims = compiledPrims,
        )
        val landImpact = OfflineLandImpactEstimator.estimatePrimforgeProject(project)

        var wallCount = 0
        var trimCount = 0
        var slabCount = 0
        for (spec in worldBoxes) {
            when (spec.category) {
                PrimCategory.WALL -> wallCount++
                PrimCategory.OPENING_TRIM -> trimCount++
                PrimCategory.SLAB -> slabCount++
            }
        }

        return FloorplanCompilationResult(
            project = project,
            prims = compiledPrims,
            wallPrimCount = wallCount,
            openingTrimPrimCount = trimCount,
            slabPrimCount = slabCount,
            linksetCount = linksetCount,
            maxSpanMeters = overallSpan,
            exceedsSingleLinksetPrims = exceedsSinglePrims,
            exceedsSingleLinksetSpan = exceedsSingleSpan,
            boundingWidthMeters = boundingWidth,
            boundingDepthMeters = boundingDepth,
            advisoryLandImpact = landImpact,
        )
    }

    /**
     * Computes the signed length adjustment at one endpoint of [wall]:
     * - Positive value extends the wall outward to cover a corner cleanly.
     * - Negative value trims the wall inward so it butts flush against a primary wall or T-junction
     *   with zero coplanar overlap (zero z-fighting).
     */
    private fun computeEndpointAdjustment(
        wall: WallGeometry,
        isStart: Boolean,
        allWalls: List<WallGeometry>,
    ): Float {
        val point = if (isStart) wall.segment.start else wall.segment.end

        // First check for T-junctions where this endpoint lands on the interior of another wall.
        var tJunctionTrim = 0f
        for (other in allWalls) {
            if (other.index == wall.index) continue
            if (isPointOnSegmentInterior(point, other)) {
                val crossSin = abs(wall.dirX * other.dirY - wall.dirY * other.dirX)
                if (crossSin > COLLINEAR_SIN_EPSILON) {
                    val trim = (other.thickness * 0.5f / crossSin)
                        .coerceAtMost(other.thickness * 0.5f * MAX_MITER_MULTIPLIER)
                    tJunctionTrim = max(tJunctionTrim, trim)
                }
            }
        }
        if (tJunctionTrim > 0f) {
            return -tJunctionTrim.coerceAtMost(wall.rawLength * 0.4f)
        }

        // Otherwise check shared corner vertices with other walls.
        val incident = ArrayList<WallGeometry>()
        for (other in allWalls) {
            if (other.index == wall.index) continue
            if (point.distanceTo(other.segment.start) <= ENDPOINT_EPSILON ||
                point.distanceTo(other.segment.end) <= ENDPOINT_EPSILON
            ) {
                val crossSin = abs(wall.dirX * other.dirY - wall.dirY * other.dirX)
                if (crossSin > COLLINEAR_SIN_EPSILON) {
                    val _ = incident.add(other)
                }
            }
        }
        if (incident.isEmpty()) return 0f

        // Deterministic priority: lowest wall index owns the corner box and extends by +otherHalfT;
        // higher-index walls trim back by -primaryHalfT so faces meet flush with zero z-fighting.
        val primary = incident.minBy { it.index }
        val crossSin = abs(wall.dirX * primary.dirY - wall.dirY * primary.dirX)
            .coerceAtLeast(COLLINEAR_SIN_EPSILON)
        return if (wall.index < primary.index) {
            val extend = (primary.thickness * 0.5f / crossSin)
                .coerceAtMost(primary.thickness * 0.5f * MAX_MITER_MULTIPLIER)
            extend.coerceAtMost(wall.rawLength * 0.25f)
        } else {
            val trim = (primary.thickness * 0.5f / crossSin)
                .coerceAtMost(primary.thickness * 0.5f * MAX_MITER_MULTIPLIER)
            -trim.coerceAtMost(wall.rawLength * 0.4f)
        }
    }

    private fun isPointOnSegmentInterior(
        point: FloorplanPoint,
        other: WallGeometry,
    ): Boolean {
        val vx = point.x - other.segment.start.x
        val vy = point.y - other.segment.start.y
        val proj = vx * other.dirX + vy * other.dirY
        if (proj <= ENDPOINT_EPSILON || proj >= other.rawLength - ENDPOINT_EPSILON) return false
        val perpDist = abs(vx * other.dirY - vy * other.dirX)
        return perpDist <= ENDPOINT_EPSILON
    }

    private fun resolveWallOpenings(
        wall: WallGeometry,
        trimmedStartDist: Float,
        trimmedEndDist: Float,
    ): List<ClampedOpening> {
        if (wall.segment.openings.isEmpty()) return emptyList()
        val sorted = wall.segment.openings.sortedBy { it.offsetMeters }
        val resolved = ArrayList<ClampedOpening>(sorted.size)
        var minNextStart = trimmedStartDist + MIN_PRIM_DIM_METERS

        for (opening in sorted) {
            val width = opening.widthMeters.takeIf { it.isFinite() && it >= MIN_PRIM_DIM_METERS } ?: continue
            val halfW = width * 0.5f
            val rawStart = opening.offsetMeters - halfW
            val rawEnd = opening.offsetMeters + halfW
            val startAlong = rawStart.coerceAtLeast(minNextStart)
            val endAlong = rawEnd.coerceAtMost(trimmedEndDist - MIN_PRIM_DIM_METERS)
            if (endAlong - startAlong < MIN_PRIM_DIM_METERS) continue

            val bottomZ = when (opening.kind) {
                FloorplanOpeningKind.DOORWAY -> 0f

                FloorplanOpeningKind.WINDOW ->
                    opening.sillHeightMeters
                        .takeIf { it.isFinite() }
                        ?.coerceIn(0f, (wall.height - MIN_PRIM_DIM_METERS).coerceAtLeast(0f))
                        ?: 0f
            }
            val openingHeight = opening.heightMeters
                .takeIf { it.isFinite() && it >= MIN_PRIM_DIM_METERS }
                ?: continue
            val topZ = (bottomZ + openingHeight).coerceAtMost(wall.height)
            if (topZ - bottomZ < MIN_PRIM_DIM_METERS) continue

            val _ = resolved.add(
                ClampedOpening(
                    id = opening.id,
                    kind = opening.kind,
                    startAlong = startAlong,
                    endAlong = endAlong,
                    bottomZ = bottomZ,
                    topZ = topZ,
                ),
            )
            minNextStart = endAlong
        }
        return resolved
    }

    private fun appendSubdividedWallSpan(
        out: MutableList<WorldBoxSpec>,
        namePrefix: String,
        wall: WallGeometry,
        centerX: Float,
        centerY: Float,
        spanStart: Float,
        spanEnd: Float,
        bottomZ: Float,
        topZ: Float,
        rotation: Quat,
        color: FloatArray,
        category: PrimCategory,
    ) {
        val totalLen = spanEnd - spanStart
        val heightZ = topZ - bottomZ
        if (totalLen < MIN_PRIM_DIM_METERS || heightZ < MIN_PRIM_DIM_METERS) return

        val tileCount = ceil(totalLen / MAX_PRIM_DIM_METERS).toInt().coerceAtLeast(1)
        val tileLen = totalLen / tileCount
        val midZ = (bottomZ + topZ) * 0.5f

        for (i in 0 until tileCount) {
            val segStart = spanStart + i * tileLen
            val segMid = segStart + tileLen * 0.5f
            val worldX = wall.segment.start.x + wall.dirX * segMid - centerX
            val worldY = wall.segment.start.y + wall.dirY * segMid - centerY
            val name = if (tileCount == 1) namePrefix else "$namePrefix (${i + 1}/$tileCount)"
            val _ = out.add(
                WorldBoxSpec(
                    name = name,
                    center = Vec3(worldX, worldY, midZ),
                    scale = Vec3(
                        tileLen.coerceIn(MIN_PRIM_DIM_METERS, MAX_PRIM_DIM_METERS),
                        wall.thickness.coerceIn(MIN_PRIM_DIM_METERS, MAX_PRIM_DIM_METERS),
                        heightZ.coerceIn(MIN_PRIM_DIM_METERS, MAX_PRIM_DIM_METERS),
                    ),
                    rotation = rotation,
                    color = color,
                    category = category,
                ),
            )
        }
    }

    private fun appendTiledSlabs(
        out: MutableList<WorldBoxSpec>,
        namePrefix: String,
        minX: Float,
        maxX: Float,
        minY: Float,
        maxY: Float,
        centerZ: Float,
        thicknessZ: Float,
        color: FloatArray,
    ) {
        val totalW = (maxX - minX).coerceAtLeast(MIN_PRIM_DIM_METERS)
        val totalD = (maxY - minY).coerceAtLeast(MIN_PRIM_DIM_METERS)
        val tilesX = ceil(totalW / MAX_PRIM_DIM_METERS).toInt().coerceAtLeast(1)
        val tilesY = ceil(totalD / MAX_PRIM_DIM_METERS).toInt().coerceAtLeast(1)
        val tileW = totalW / tilesX
        val tileD = totalD / tilesY
        val totalTiles = tilesX * tilesY
        var tileIdx = 0
        for (ix in 0 until tilesX) {
            val cx = minX + (ix + 0.5f) * tileW
            for (iy in 0 until tilesY) {
                tileIdx++
                val cy = minY + (iy + 0.5f) * tileD
                val name = if (totalTiles == 1) namePrefix else "$namePrefix ($tileIdx/$totalTiles)"
                val _ = out.add(
                    WorldBoxSpec(
                        name = name,
                        center = Vec3(cx, cy, centerZ),
                        scale = Vec3(
                            tileW.coerceIn(MIN_PRIM_DIM_METERS, MAX_PRIM_DIM_METERS),
                            tileD.coerceIn(MIN_PRIM_DIM_METERS, MAX_PRIM_DIM_METERS),
                            thicknessZ.coerceIn(MIN_PRIM_DIM_METERS, MAX_PRIM_DIM_METERS),
                        ),
                        rotation = Quat.IDENTITY,
                        color = color,
                        category = PrimCategory.SLAB,
                    ),
                )
            }
        }
    }

    private fun buildLinkedLocalScenePrims(
        worldBoxes: List<WorldBoxSpec>,
        linkMode: FloorplanLinkMode,
    ): List<LocalScenePrim> {
        if (worldBoxes.isEmpty()) return emptyList()
        val groups: List<List<WorldBoxSpec>> = when (linkMode) {
            FloorplanLinkMode.SINGLE_LINKSET -> listOf(worldBoxes)
            FloorplanLinkMode.AUTO_PARTITION_LINKSETS -> partitionIntoCompliantLinksets(worldBoxes)
        }

        val result = ArrayList<LocalScenePrim>(worldBoxes.size)
        var nextLocalId = 1L
        for (group in groups) {
            val rootSpec = group.first()
            val rootId = nextLocalId++
            val rootRot = rootSpec.rotation.normalized()
            val invRootRot = rootRot.inverse().normalized()

            val _ = result.add(
                toLocalScenePrim(
                    localId = rootId,
                    parentId = 0L,
                    linkOrder = 0,
                    spec = rootSpec,
                    storedPos = rootSpec.center,
                    storedRot = rootRot,
                ),
            )

            for (childIndex in 1 until group.size) {
                val childSpec = group[childIndex]
                val childId = nextLocalId++
                val localPos = invRootRot.rotate(childSpec.center - rootSpec.center)
                val localRot = (invRootRot * childSpec.rotation.normalized()).normalized()
                val _ = result.add(
                    toLocalScenePrim(
                        localId = childId,
                        parentId = rootId,
                        linkOrder = childIndex,
                        spec = childSpec,
                        storedPos = localPos,
                        storedRot = localRot,
                    ),
                )
            }
        }
        return result
    }

    private fun partitionIntoCompliantLinksets(worldBoxes: List<WorldBoxSpec>): List<List<WorldBoxSpec>> {
        val groups = ArrayList<ArrayList<WorldBoxSpec>>()
        for (spec in worldBoxes) {
            var placed = false
            for (group in groups) {
                if (group.size >= LinksetRules.MAX_LINKSET_PRIMS) continue
                val fitsDistance = group.all { existing ->
                    distanceMeters(existing.center, spec.center) <= LinksetRules.MAX_LINK_DISTANCE_METERS
                }
                if (fitsDistance) {
                    val _ = group.add(spec)
                    placed = true
                    break
                }
            }
            if (!placed) {
                val _ = groups.add(arrayListOf(spec))
            }
        }
        return groups
    }

    private fun toLocalScenePrim(
        localId: Long,
        parentId: Long,
        linkOrder: Int,
        spec: WorldBoxSpec,
        storedPos: Vec3,
        storedRot: Quat,
    ): LocalScenePrim = LocalScenePrim(
        localId = localId,
        name = spec.name,
        x = storedPos.x,
        y = storedPos.y,
        z = storedPos.z,
        sx = spec.scale.x,
        sy = spec.scale.y,
        sz = spec.scale.z,
        fullId = UUID(0x464C504EL, localId),
        parentId = parentId,
        linkOrder = linkOrder,
        rotation = storedRot,
        params = PrimParams(),
        textures = TextureEntry(
            default = FaceAppearance(
                textureId = FaceAppearance.BLANK_ID,
                color = spec.color.copyOf(),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            faces = emptyMap(),
        ),
    )

    private fun distanceMeters(a: Vec3, b: Vec3): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun sanitizeDim(value: Float, minVal: Float, maxVal: Float, fallback: Float): Float = if (value.isFinite()) {
        value.coerceIn(minVal, maxVal)
    } else {
        fallback
    }

    private fun deterministicProjectId(name: String, prims: List<LocalScenePrim>): String {
        val seed = buildString {
            append("floorplan:")
            append(name)
            append(':')
            append(prims.size)
            for (prim in prims.take(16)) {
                append('|')
                append(prim.localId)
                append(',')
                append((prim.x * 100f).toInt())
                append(',')
                append((prim.y * 100f).toInt())
            }
        }
        return UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8)).toString()
    }

    private val WALL_COLOR = floatArrayOf(0.90f, 0.88f, 0.84f, 1.0f)
    private val TRIM_COLOR = floatArrayOf(0.84f, 0.82f, 0.78f, 1.0f)
    private val FLOOR_SLAB_COLOR = floatArrayOf(0.72f, 0.70f, 0.66f, 1.0f)
    private val CEILING_SLAB_COLOR = floatArrayOf(0.94f, 0.94f, 0.92f, 1.0f)
}
