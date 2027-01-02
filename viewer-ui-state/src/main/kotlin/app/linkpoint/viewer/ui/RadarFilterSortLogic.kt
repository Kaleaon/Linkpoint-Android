package app.linkpoint.viewer.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.SafetyWatchlistEntry
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.RadarPerimeterStyle
import app.linkpoint.viewer.theme.resolveTacticalStrokeTokens
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PIP_BOY_CROSSHAIR_ALPHA
import app.linkpoint.viewer.ui.components.PipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.drawPipBoyRadarScope
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

enum class RadarAvatarFilter {
    ALL,
    WATCHLIST,
    CHAT_RANGE,
    FRIENDS,
    SAME_PARCEL,
    SAME_ALTITUDE,
    HEAVY,
}

enum class RadarAvatarSort {
    DISTANCE,
    NAME,
    ALTITUDE,
    FRIENDS_FIRST,
    AGE,
    TIME_IN_REGION,
    COMPLEXITY,
}

enum class RadarObjectFilter {
    ALL,
    CHAT_RANGE,
    SCRIPTED,
    LIGHTS,
    ATTACHMENTS,
}

enum class RadarObjectSort {
    DISTANCE,
    NAME,
    ALTITUDE,
}

/**
 * Pure, JVM-testable filtering, sorting, and RLVa gating logic for [RadarScreen].
 */
object RadarFilterSortLogic {
    /** Matches the 4 m coarse-location z quantization step in `ViewerSession.applyCoarse`. */
    const val SAME_ALTITUDE_THRESHOLD_METERS = 4

    fun effectiveAvatarSearchQuery(query: String, hideNames: Boolean): String = if (hideNames) "" else query.trim()

    fun effectiveAvatarFilter(
        filter: RadarAvatarFilter,
        hideLocation: Boolean,
        hideNames: Boolean = false,
    ): RadarAvatarFilter = when {
        hideNames && filter == RadarAvatarFilter.WATCHLIST -> RadarAvatarFilter.ALL

        hideLocation &&
            (filter == RadarAvatarFilter.SAME_ALTITUDE || filter == RadarAvatarFilter.SAME_PARCEL) ->
            RadarAvatarFilter.ALL

        else -> filter
    }

    fun effectiveAvatarSort(
        sort: RadarAvatarSort,
        hideNames: Boolean,
        hideLocation: Boolean,
    ): RadarAvatarSort = when {
        hideNames && (sort == RadarAvatarSort.NAME || sort == RadarAvatarSort.AGE) -> RadarAvatarSort.DISTANCE
        hideLocation && sort == RadarAvatarSort.ALTITUDE -> RadarAvatarSort.DISTANCE
        else -> sort
    }

    /** Formats a resident's dwell time in the current region as fixed-width `HH:MM:SS` tabular numerals. */
    fun formatRadarDwellTime(elapsedMs: Long): String {
        val totalSeconds = (elapsedMs.coerceAtLeast(0L)) / 1_000L
        val hours = totalSeconds / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.ROOT, "%02d:%02d:%02d", hours, minutes, seconds)
    }

    /** Formats a resident's account age in whole days using locale-aware grouping separators. */
    fun formatRadarAgeDays(
        ageDays: Int,
        locale: Locale = Locale.getDefault(),
    ): String = NumberFormat.getIntegerInstance(locale).format(ageDays.coerceAtLeast(0))

    fun effectiveObjectSort(sort: RadarObjectSort, hideLocation: Boolean): RadarObjectSort = if (hideLocation && sort == RadarObjectSort.ALTITUDE) {
        RadarObjectSort.DISTANCE
    } else {
        sort
    }

    fun avatarDistanceMeters(avatar: NearbyAvatar, selfX: Float, selfY: Float): Float = avatar.distance?.toFloat()
        ?: hypot((avatar.x - selfX).toDouble(), (avatar.y - selfY).toDouble()).toFloat()

    fun isSameAltitude(targetZ: Float, selfZ: Float): Boolean = RadarAccessibility.saturatingRoundedMeters(targetZ - selfZ)
        ?.let { altitudeSortKey(it) <= SAME_ALTITUDE_THRESHOLD_METERS } == true

    /**
     * Altitude sort key: unknown (null) and saturated-extreme deltas sort
     * last; abs(Int.MIN_VALUE) would overflow negative and sort first.
     */
    private fun altitudeSortKey(deltaMeters: Int?): Int = when {
        deltaMeters == null || deltaMeters == Int.MIN_VALUE -> Int.MAX_VALUE
        else -> abs(deltaMeters)
    }

    fun filterAndSortAvatars(
        avatars: List<NearbyAvatar>,
        query: String,
        filter: RadarAvatarFilter,
        sort: RadarAvatarSort,
        friendIds: Set<UUID>,
        selfX: Float,
        selfY: Float,
        selfZ: Float,
        hideNames: Boolean,
        hideLocation: Boolean,
        locale: Locale = Locale.getDefault(),
        complexityReports: Map<UUID, AvatarComplexityReport> = emptyMap(),
        maxAvatarComplexity: Int = AvatarComplexity.DEFAULT_MAX_COMPLEXITY,
        watchlistEntries: Map<UUID, SafetyWatchlistEntry> = emptyMap(),
    ): List<NearbyAvatar> {
        val needle = effectiveAvatarSearchQuery(query, hideNames).lowercase()
        val activeFilter = effectiveAvatarFilter(filter, hideLocation, hideNames)
        val activeSort = effectiveAvatarSort(sort, hideNames, hideLocation)

        val filtered = avatars.filter { avatar ->
            val matchesQuery = needle.isEmpty() ||
                avatar.name.orEmpty().lowercase().contains(needle)
            if (!matchesQuery) return@filter false

            when (activeFilter) {
                RadarAvatarFilter.ALL -> true

                RadarAvatarFilter.WATCHLIST -> avatar.id in watchlistEntries

                RadarAvatarFilter.CHAT_RANGE ->
                    avatarDistanceMeters(avatar, selfX, selfY) <= RadarAccessibility.SAY_RANGE_METERS

                RadarAvatarFilter.FRIENDS -> avatar.id in friendIds

                RadarAvatarFilter.SAME_PARCEL -> avatar.isOnSameParcel

                RadarAvatarFilter.SAME_ALTITUDE -> isSameAltitude(avatar.z.toFloat(), selfZ)

                RadarAvatarFilter.HEAVY ->
                    complexityReports[avatar.id]?.let {
                        AvatarComplexity.isHeavy(it, maxAvatarComplexity)
                    } == true
            }
        }

        val nameComparator = LocaleFormatters.nullableBlankLastComparator(locale = locale)
        val comparator = when (activeSort) {
            RadarAvatarSort.DISTANCE -> Comparator<NearbyAvatar> { a, b ->
                val distCmp = avatarDistanceMeters(a, selfX, selfY)
                    .compareTo(avatarDistanceMeters(b, selfX, selfY))
                if (distCmp != 0) return@Comparator distCmp
                if (!hideNames) {
                    val nameCmp = compareNullableNames(a.name, b.name, nameComparator)
                    if (nameCmp != 0) return@Comparator nameCmp
                }
                a.id.toString().compareTo(b.id.toString())
            }

            RadarAvatarSort.NAME -> Comparator<NearbyAvatar> { a, b ->
                val nameCmp = compareNullableNames(a.name, b.name, nameComparator)
                if (nameCmp != 0) return@Comparator nameCmp
                val distCmp = avatarDistanceMeters(a, selfX, selfY)
                    .compareTo(avatarDistanceMeters(b, selfX, selfY))
                if (distCmp != 0) return@Comparator distCmp
                a.id.toString().compareTo(b.id.toString())
            }

            RadarAvatarSort.ALTITUDE -> Comparator<NearbyAvatar> { a, b ->
                val deltaA = RadarAccessibility.saturatingRoundedMeters(a.z.toFloat() - selfZ)
                val deltaB = RadarAccessibility.saturatingRoundedMeters(b.z.toFloat() - selfZ)
                val absCmp = altitudeSortKey(deltaA).compareTo(altitudeSortKey(deltaB))
                if (absCmp != 0) return@Comparator absCmp
                val signedCmp = (deltaA ?: Int.MAX_VALUE).compareTo(deltaB ?: Int.MAX_VALUE)
                if (signedCmp != 0) return@Comparator signedCmp
                val distCmp = avatarDistanceMeters(a, selfX, selfY)
                    .compareTo(avatarDistanceMeters(b, selfX, selfY))
                if (distCmp != 0) return@Comparator distCmp
                if (!hideNames) {
                    val nameCmp = compareNullableNames(a.name, b.name, nameComparator)
                    if (nameCmp != 0) return@Comparator nameCmp
                }
                a.id.toString().compareTo(b.id.toString())
            }

            RadarAvatarSort.FRIENDS_FIRST -> Comparator<NearbyAvatar> { a, b ->
                val friendA = if (a.id in friendIds) 0 else 1
                val friendB = if (b.id in friendIds) 0 else 1
                val friendCmp = friendA.compareTo(friendB)
                if (friendCmp != 0) return@Comparator friendCmp
                val distCmp = avatarDistanceMeters(a, selfX, selfY)
                    .compareTo(avatarDistanceMeters(b, selfX, selfY))
                if (distCmp != 0) return@Comparator distCmp
                if (!hideNames) {
                    val nameCmp = compareNullableNames(a.name, b.name, nameComparator)
                    if (nameCmp != 0) return@Comparator nameCmp
                }
                a.id.toString().compareTo(b.id.toString())
            }

            RadarAvatarSort.AGE -> Comparator<NearbyAvatar> { a, b ->
                val ageA = a.ageDays
                val ageB = b.ageDays
                val ageCmp = when {
                    ageA == null && ageB == null -> 0
                    ageA == null -> 1
                    ageB == null -> -1
                    else -> ageA.compareTo(ageB)
                }
                if (ageCmp != 0) return@Comparator ageCmp
                val distCmp = avatarDistanceMeters(a, selfX, selfY)
                    .compareTo(avatarDistanceMeters(b, selfX, selfY))
                if (distCmp != 0) return@Comparator distCmp
                if (!hideNames) {
                    val nameCmp = compareNullableNames(a.name, b.name, nameComparator)
                    if (nameCmp != 0) return@Comparator nameCmp
                }
                a.id.toString().compareTo(b.id.toString())
            }

            RadarAvatarSort.TIME_IN_REGION -> Comparator<NearbyAvatar> { a, b ->
                val firstA = a.firstSeenMs
                val firstB = b.firstSeenMs
                val firstCmp = when {
                    firstA == null && firstB == null -> 0
                    firstA == null -> 1
                    firstB == null -> -1
                    else -> firstA.compareTo(firstB)
                }
                if (firstCmp != 0) return@Comparator firstCmp
                val distCmp = avatarDistanceMeters(a, selfX, selfY)
                    .compareTo(avatarDistanceMeters(b, selfX, selfY))
                if (distCmp != 0) return@Comparator distCmp
                if (!hideNames) {
                    val nameCmp = compareNullableNames(a.name, b.name, nameComparator)
                    if (nameCmp != 0) return@Comparator nameCmp
                }
                a.id.toString().compareTo(b.id.toString())
            }

            RadarAvatarSort.COMPLEXITY -> Comparator<NearbyAvatar> { a, b ->
                val scoreA = complexityReports[a.id]?.score
                val scoreB = complexityReports[b.id]?.score
                val scoreCmp = when {
                    scoreA == null && scoreB == null -> 0
                    scoreA == null -> 1
                    scoreB == null -> -1
                    else -> scoreB.compareTo(scoreA)
                }
                if (scoreCmp != 0) return@Comparator scoreCmp
                val distCmp = avatarDistanceMeters(a, selfX, selfY)
                    .compareTo(avatarDistanceMeters(b, selfX, selfY))
                if (distCmp != 0) return@Comparator distCmp
                a.id.toString().compareTo(b.id.toString())
            }
        }

        val effectiveComparator = if (activeFilter == RadarAvatarFilter.WATCHLIST && !hideNames) {
            Comparator<NearbyAvatar> { a, b ->
                val rankA = watchlistEntries[a.id]?.tier?.severityRank ?: -1
                val rankB = watchlistEntries[b.id]?.tier?.severityRank ?: -1
                val rankCmp = rankB.compareTo(rankA)
                if (rankCmp != 0) rankCmp else comparator.compare(a, b)
            }
        } else {
            comparator
        }

        return filtered.sortedWith(effectiveComparator)
    }

    fun buildObjectAreaSearchQuery(
        query: String,
        filter: RadarObjectFilter,
        sort: RadarObjectSort,
        hideLocation: Boolean,
    ): AreaSearchQuery {
        val activeSort = effectiveObjectSort(sort, hideLocation)
        return AreaSearchQuery(
            text = query.trim(),
            includeObjects = true,
            includeAvatars = false,
            onlyScripted = filter == RadarObjectFilter.SCRIPTED,
            onlyLights = filter == RadarObjectFilter.LIGHTS,
            onlyAttachments = filter == RadarObjectFilter.ATTACHMENTS,
            maxDistanceMeters = if (filter == RadarObjectFilter.CHAT_RANGE) {
                RadarAccessibility.SAY_RANGE_METERS
            } else {
                Float.POSITIVE_INFINITY
            },
            sortByDistance = activeSort != RadarObjectSort.NAME,
        )
    }

    fun sortObjectsForRadar(
        items: List<AreaSearchItem>,
        sort: RadarObjectSort,
        selfZ: Float,
        hideLocation: Boolean,
        locale: Locale = Locale.getDefault(),
    ): List<AreaSearchItem> {
        val activeSort = effectiveObjectSort(sort, hideLocation)
        val nameComparator = LocaleFormatters.nullableBlankLastComparator(locale = locale)
        val comparator = when (activeSort) {
            RadarObjectSort.DISTANCE -> Comparator<AreaSearchItem> { a, b ->
                val distCmp = a.distanceMeters.compareTo(b.distanceMeters)
                if (distCmp != 0) return@Comparator distCmp
                val nameCmp = compareNullableNames(a.name, b.name, nameComparator)
                if (nameCmp != 0) return@Comparator nameCmp
                a.localId.compareTo(b.localId)
            }

            RadarObjectSort.NAME -> Comparator<AreaSearchItem> { a, b ->
                val nameCmp = compareNullableNames(a.name, b.name, nameComparator)
                if (nameCmp != 0) return@Comparator nameCmp
                val distCmp = a.distanceMeters.compareTo(b.distanceMeters)
                if (distCmp != 0) return@Comparator distCmp
                a.localId.compareTo(b.localId)
            }

            RadarObjectSort.ALTITUDE -> Comparator<AreaSearchItem> { a, b ->
                val deltaA = RadarAccessibility.saturatingRoundedMeters(a.worldPos.z - selfZ)
                val deltaB = RadarAccessibility.saturatingRoundedMeters(b.worldPos.z - selfZ)
                val absCmp = altitudeSortKey(deltaA).compareTo(altitudeSortKey(deltaB))
                if (absCmp != 0) return@Comparator absCmp
                val signedCmp = (deltaA ?: Int.MAX_VALUE).compareTo(deltaB ?: Int.MAX_VALUE)
                if (signedCmp != 0) return@Comparator signedCmp
                val distCmp = a.distanceMeters.compareTo(b.distanceMeters)
                if (distCmp != 0) return@Comparator distCmp
                a.localId.compareTo(b.localId)
            }
        }
        return items.sortedWith(comparator)
    }

    private fun compareNullableNames(
        a: String?,
        b: String?,
        nameComparator: Comparator<String?>,
    ): Int = nameComparator.compare(a, b)
}

@Immutable
data class StargateRadarTickColors(
    val primaryTick: Color,
    val secondaryTick: Color,
    val halo: Color,
)

fun resolveStargateRadarTickColors(
    primary: Color,
    secondary: Color,
    reticleHalo: Color,
    highContrast: Boolean = false,
): StargateRadarTickColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val opaqueHalo = reticleHalo.copy(alpha = 1f)
    return StargateRadarTickColors(
        primaryTick = ColorContrast.ensureMinContrast(
            fg = primary,
            bg = opaqueHalo,
            minRatio = chromeFloor,
        ),
        secondaryTick = ColorContrast.ensureMinContrast(
            fg = secondary,
            bg = opaqueHalo,
            minRatio = chromeFloor,
        ),
        halo = opaqueHalo,
    )
}

@Immutable
data class StargatePeopleRadarColors(
    val crosshair: Color,
    val whisperRing: Color,
    val chatRing: Color,
    val shoutRing: Color,
)

fun resolveStargatePeopleRadarColors(
    reticleStroke: Color,
    primary: Color,
    okColor: Color,
    tertiary: Color,
    radarSurfaceColor: Color,
    highContrast: Boolean = false,
): StargatePeopleRadarColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val opaqueSurface = radarSurfaceColor.copy(alpha = 1f)
    fun resolveStroke(tint: Color, preferredAlpha: Float): Color {
        val effectiveAlpha = if (highContrast) 1f else preferredAlpha
        return ColorContrast.ensureMinContrast(
            fg = ColorContrast.compositeOver(tint.copy(alpha = effectiveAlpha), opaqueSurface),
            bg = opaqueSurface,
            minRatio = chromeFloor,
        )
    }
    return StargatePeopleRadarColors(
        crosshair = resolveStroke(reticleStroke, 0.55f),
        whisperRing = resolveStroke(primary, 0.65f),
        chatRing = resolveStroke(okColor, 0.55f),
        shoutRing = resolveStroke(tertiary, 0.45f),
    )
}

@Immutable
data class StandardPeopleRadarColors(
    val whisperRing: Color,
    val chatRing: Color,
    val shoutRing: Color,
    val standardOutlineCrosshair: Color,
    val topPivotCrosshair: Color,
)

fun resolveStandardPeopleRadarColors(
    primary: Color,
    okColor: Color,
    tertiary: Color,
    outline: Color,
    radarSurfaceColor: Color,
    highContrast: Boolean = false,
): StandardPeopleRadarColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val opaqueSurface = radarSurfaceColor.copy(alpha = 1f)
    fun resolveStroke(tint: Color, preferredAlpha: Float): Color {
        val effectiveAlpha = if (highContrast) 1f else preferredAlpha
        return ColorContrast.ensureMinContrast(
            fg = ColorContrast.compositeOver(tint.copy(alpha = effectiveAlpha), opaqueSurface),
            bg = opaqueSurface,
            minRatio = chromeFloor,
        )
    }
    return StandardPeopleRadarColors(
        whisperRing = resolveStroke(primary, 0.65f),
        chatRing = resolveStroke(okColor, 0.55f),
        shoutRing = resolveStroke(tertiary, 0.45f),
        standardOutlineCrosshair = resolveStroke(outline, 0.40f),
        topPivotCrosshair = resolveStroke(primary, 0.45f),
    )
}

@Immutable
data class CyberpunkRadarColors(
    val crosshair: Color,
    val perimeter: Color,
    val cardinalTick: Color,
    val diagonalTick: Color,
    val whisperRing: Color,
    val chatRing: Color,
    val shoutRing: Color,
    val halo: Color? = null,
)

fun resolveCyberpunkRadarColors(
    primary: Color,
    secondary: Color,
    tertiary: Color,
    okColor: Color,
    radarSurfaceColor: Color,
    highContrast: Boolean = false,
    reticleHalo: Color? = null,
): CyberpunkRadarColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val opaqueSurface = radarSurfaceColor.copy(alpha = 1f)
    val opaqueHalo = reticleHalo?.copy(alpha = 1f)
    val chromeBackdrop = opaqueHalo ?: opaqueSurface
    fun resolveStroke(tint: Color, preferredAlpha: Float, backdrop: Color): Color {
        val effectiveAlpha = if (highContrast) 1f else preferredAlpha
        return ColorContrast.ensureMinContrast(
            fg = ColorContrast.compositeOver(tint.copy(alpha = effectiveAlpha), backdrop),
            bg = backdrop,
            minRatio = chromeFloor,
        )
    }
    return CyberpunkRadarColors(
        crosshair = resolveStroke(primary, 0.45f, chromeBackdrop),
        perimeter = resolveStroke(primary, 0.55f, chromeBackdrop),
        cardinalTick = resolveStroke(primary, 1f, chromeBackdrop),
        diagonalTick = resolveStroke(secondary, 0.75f, chromeBackdrop),
        whisperRing = resolveStroke(primary, 0.65f, opaqueSurface),
        chatRing = resolveStroke(okColor, 0.55f, opaqueSurface),
        shoutRing = resolveStroke(tertiary, 0.45f, opaqueSurface),
        halo = opaqueHalo,
    )
}

@Immutable
data class OrbitalDualRingColors(
    val innerRing: Color,
    val outerRing: Color,
    val halo: Color,
)

fun resolveOrbitalDualRingColors(
    primary: Color,
    secondary: Color,
    reticleHalo: Color,
    radarSurfaceColor: Color,
    highContrast: Boolean = false,
): OrbitalDualRingColors {
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val opaqueHalo = reticleHalo.copy(alpha = 1f)
    val opaqueSurface = radarSurfaceColor.copy(alpha = 1f)
    val haloContrastsSurface = ColorContrast.contrastRatio(opaqueHalo, opaqueSurface) >= chromeFloor
    fun resolveRingStroke(tint: Color, preferredAlpha: Float): Color {
        val effectiveAlpha = if (highContrast) 1f else preferredAlpha
        val composited = ColorContrast.compositeOver(tint.copy(alpha = effectiveAlpha), opaqueHalo)
        val clamped = if (haloContrastsSurface) {
            ColorContrast.ensureMinContrast(
                fg = composited,
                bg = opaqueHalo,
                minRatio = chromeFloor,
            )
        } else {
            ColorContrast.ensureMinContrastAgainstBoth(
                fg = composited,
                bg1 = opaqueHalo,
                bg2 = opaqueSurface,
                minRatio = chromeFloor,
            )
        }
        return ColorContrast.ensureMinContrast(
            fg = clamped,
            bg = opaqueHalo,
            minRatio = chromeFloor,
        )
    }
    return OrbitalDualRingColors(
        innerRing = resolveRingStroke(secondary, 1f),
        outerRing = resolveRingStroke(primary, 0.35f),
        halo = opaqueHalo,
    )
}

private const val ORBITAL_INNER_PERIMETER_STROKE_PX = 3f
private const val ORBITAL_OUTER_PERIMETER_STROKE_PX = 1.25f
private const val ORBITAL_OUTER_RING_OFFSET_PX = 3f
private const val ORBITAL_HALO_PAD_DP = 2f

private val LIQUID_GLASS_PERIMETER_STROKE = Stroke(width = 3.5f)
private val ORBITAL_INNER_PERIMETER_STROKE = Stroke(width = ORBITAL_INNER_PERIMETER_STROKE_PX)
private val ORBITAL_OUTER_PERIMETER_STROKE = Stroke(width = ORBITAL_OUTER_PERIMETER_STROKE_PX)
private val RETRO_BEVEL_PERIMETER_STROKE = Stroke(width = 1.5f)
private val GLOSS_SPECULAR_PERIMETER_STROKE = Stroke(width = 2.5f)
private val XMB_SILK_PERIMETER_STROKE = Stroke(width = 1.25f)

fun DrawScope.drawRadarTacticalPerimeter(
    navChrome: NavChrome,
    scopeCenter: Offset,
    shoutRadius: Float,
    primary: Color,
    secondary: Color,
    subtlePrimaryTint: Color,
    reticleStroke: Color,
    reticleHalo: Color,
    specularHighlight: Color,
    radarSurfaceColor: Color,
    cyberpunkRadarColors: CyberpunkRadarColors? = null,
    pipBoyTokens: PipBoyRuntimeContrastTokens? = null,
    artDecoRadarColors: ArtDecoRadarColors? = null,
    stargateTickColors: StargateRadarTickColors? = null,
    orbitalDualRingColors: OrbitalDualRingColors? = null,
    highContrast: Boolean = false,
) {
    when (LookResolver.radarChromeProfileFor(navChrome).perimeterStyle) {
        RadarPerimeterStyle.PIP_BOY_SCOPE -> {
            drawPipBoyRadarScope(
                scopeCenter = scopeCenter,
                outerRadius = shoutRadius,
                primary = pipBoyTokens?.scopeCardinalTick ?: primary,
                reticleStroke = pipBoyTokens?.scopeMinorTick ?: reticleStroke,
                crosshairColor = pipBoyTokens?.scopeCrosshair ?: reticleStroke.copy(alpha = PIP_BOY_CROSSHAIR_ALPHA),
                haloColor = pipBoyTokens?.scopeHalo ?: Color.Transparent,
            )
        }

        RadarPerimeterStyle.STARGATE_CHEVRONS -> {
            val tickColors = stargateTickColors ?: resolveStargateRadarTickColors(
                primary = primary,
                secondary = secondary,
                reticleHalo = reticleHalo,
            )
            val tickHaloPadPx = 2.dp.toPx()
            for (i in 0 until 7) {
                val angleRad = (-90.0 + i * (360.0 / 7.0)) * PI / 180.0
                val cosA = cos(angleRad).toFloat()
                val sinA = sin(angleRad).toFloat()
                val outer = shoutRadius + 4f
                val inner = shoutRadius - 8f
                val tickStart = Offset(scopeCenter.x + cosA * inner, scopeCenter.y + sinA * inner)
                val tickEnd = Offset(scopeCenter.x + cosA * outer, scopeCenter.y + sinA * outer)
                val tickStrokeWidth = if (i == 0) 3.2f else 2.2f
                drawLine(
                    color = tickColors.halo,
                    start = tickStart,
                    end = tickEnd,
                    strokeWidth = tickStrokeWidth + tickHaloPadPx,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = if (i == 0) tickColors.primaryTick else tickColors.secondaryTick,
                    start = tickStart,
                    end = tickEnd,
                    strokeWidth = tickStrokeWidth,
                    cap = StrokeCap.Round,
                )
            }
        }

        RadarPerimeterStyle.LIQUID_GLASS_HALO -> {
            drawCircle(
                color = reticleHalo,
                radius = shoutRadius,
                center = scopeCenter,
                style = LIQUID_GLASS_PERIMETER_STROKE,
            )
        }

        RadarPerimeterStyle.ORBITAL_DUAL_RING -> {
            val ringColors = orbitalDualRingColors ?: resolveOrbitalDualRingColors(
                primary = primary,
                secondary = secondary,
                reticleHalo = reticleHalo,
                radarSurfaceColor = radarSurfaceColor,
            )
            val haloPadPx = ORBITAL_HALO_PAD_DP.dp.toPx()
            drawCircle(
                color = ringColors.halo,
                radius = shoutRadius,
                center = scopeCenter,
                style = Stroke(width = ORBITAL_INNER_PERIMETER_STROKE_PX + haloPadPx),
            )
            drawCircle(
                color = ringColors.halo,
                radius = shoutRadius + ORBITAL_OUTER_RING_OFFSET_PX,
                center = scopeCenter,
                style = Stroke(width = ORBITAL_OUTER_PERIMETER_STROKE_PX + haloPadPx),
            )
            drawCircle(
                color = ringColors.innerRing,
                radius = shoutRadius,
                center = scopeCenter,
                style = ORBITAL_INNER_PERIMETER_STROKE,
            )
            drawCircle(
                color = ringColors.outerRing,
                radius = shoutRadius + ORBITAL_OUTER_RING_OFFSET_PX,
                center = scopeCenter,
                style = ORBITAL_OUTER_PERIMETER_STROKE,
            )
        }

        RadarPerimeterStyle.M3_SUBTLE_FILL -> {
            drawCircle(
                color = subtlePrimaryTint,
                radius = shoutRadius,
                center = scopeCenter,
            )
        }

        RadarPerimeterStyle.RETRO_BEVEL_RING -> {
            drawCircle(
                color = primary.copy(alpha = 0.50f),
                radius = shoutRadius,
                center = scopeCenter,
                style = RETRO_BEVEL_PERIMETER_STROKE,
            )
        }

        RadarPerimeterStyle.GLOSS_SPECULAR_RING -> {
            drawCircle(
                color = specularHighlight.copy(alpha = 0.28f),
                radius = shoutRadius,
                center = scopeCenter,
                style = GLOSS_SPECULAR_PERIMETER_STROKE,
            )
        }

        RadarPerimeterStyle.XMB_SILK_RING -> {
            drawCircle(
                color = primary.copy(alpha = 0.35f),
                radius = shoutRadius,
                center = scopeCenter,
                style = XMB_SILK_PERIMETER_STROKE,
            )
        }

        RadarPerimeterStyle.CYBERPUNK_CHAMFER -> drawCyberpunkRadarPerimeter(
            scopeCenter = scopeCenter,
            shoutRadius = shoutRadius,
            colors = cyberpunkRadarColors ?: resolveCyberpunkRadarColors(
                primary = primary,
                secondary = secondary,
                tertiary = primary,
                okColor = primary,
                radarSurfaceColor = radarSurfaceColor,
            ),
            highContrast = highContrast,
        )

        RadarPerimeterStyle.TOP_PIVOT_TICKS -> drawTopPivotRadarTicks(
            scopeCenter = scopeCenter,
            shoutRadius = shoutRadius,
            primary = primary,
            reticleStroke = reticleStroke,
        )

        RadarPerimeterStyle.ART_DECO_PERIMETER -> drawArtDecoRadarPerimeter(
            scopeCenter = scopeCenter,
            shoutRadius = shoutRadius,
            colors = artDecoRadarColors ?: resolveArtDecoRadarColors(
                metallic = null,
                primary = primary,
                secondary = secondary,
                tertiary = primary,
                okColor = primary,
                radarSurfaceColor = radarSurfaceColor,
            ),
        )

        RadarPerimeterStyle.STANDARD -> Unit
    }
}

private const val CYBERPUNK_HALO_PAD_DP = 2f

private fun DrawScope.drawCyberpunkRadarPerimeter(
    scopeCenter: Offset,
    shoutRadius: Float,
    colors: CyberpunkRadarColors,
    highContrast: Boolean = false,
) {
    val strokeTokens = resolveTacticalStrokeTokens(highContrast)
    val perimeterStrokePx = strokeTokens.radarPerimeter.toPx()
    val cardinalTickStrokePx = strokeTokens.radarCardinalTick.toPx()
    val diagonalTickStrokePx = strokeTokens.radarDiagonalTick.toPx()
    val halo = colors.halo
    if (halo != null) {
        val haloPadPx = CYBERPUNK_HALO_PAD_DP.dp.toPx()
        // Octagonal chamfered wireframe perimeter aligned to shoutRadius (zero Path allocations)
        drawCyberpunkOctagonWireframe(
            center = scopeCenter,
            radius = shoutRadius,
            strokeColor = colors.perimeter,
            haloColor = halo,
            strokeWidthPx = perimeterStrokePx,
            haloPadPx = haloPadPx,
        )
        // Radial neon sweep ticks at cardinal and diagonal angles
        for (i in 0 until 8) {
            val angleRad = (i * 45.0) * PI / 180.0
            val isCardinal = i % 2 == 0
            val innerR = shoutRadius - if (isCardinal) 10f else 6f
            val outerR = shoutRadius + if (isCardinal) 4f else 2f
            val cosA = cos(angleRad).toFloat()
            val sinA = sin(angleRad).toFloat()
            drawCyberpunkDualHaloLine(
                start = Offset(scopeCenter.x + cosA * innerR, scopeCenter.y + sinA * innerR),
                end = Offset(scopeCenter.x + cosA * outerR, scopeCenter.y + sinA * outerR),
                strokeColor = if (isCardinal) colors.cardinalTick else colors.diagonalTick,
                haloColor = halo,
                strokeWidthPx = if (isCardinal) cardinalTickStrokePx else diagonalTickStrokePx,
                haloPadPx = haloPadPx,
            )
        }
        return
    }
    // Octagonal chamfered wireframe perimeter aligned to shoutRadius (zero Path allocations)
    for (i in 0 until 8) {
        val a0 = (22.5 + i * 45.0) * PI / 180.0
        val a1 = (22.5 + ((i + 1) % 8) * 45.0) * PI / 180.0
        drawLine(
            color = colors.perimeter,
            start = Offset(
                scopeCenter.x + cos(a0).toFloat() * shoutRadius,
                scopeCenter.y + sin(a0).toFloat() * shoutRadius,
            ),
            end = Offset(
                scopeCenter.x + cos(a1).toFloat() * shoutRadius,
                scopeCenter.y + sin(a1).toFloat() * shoutRadius,
            ),
            strokeWidth = perimeterStrokePx,
        )
    }
    // Radial neon sweep ticks at cardinal and diagonal angles
    for (i in 0 until 8) {
        val angleRad = (i * 45.0) * PI / 180.0
        val isCardinal = i % 2 == 0
        val innerR = shoutRadius - if (isCardinal) 10f else 6f
        val outerR = shoutRadius + if (isCardinal) 4f else 2f
        val cosA = cos(angleRad).toFloat()
        val sinA = sin(angleRad).toFloat()
        drawLine(
            color = if (isCardinal) colors.cardinalTick else colors.diagonalTick,
            start = Offset(scopeCenter.x + cosA * innerR, scopeCenter.y + sinA * innerR),
            end = Offset(scopeCenter.x + cosA * outerR, scopeCenter.y + sinA * outerR),
            strokeWidth = if (isCardinal) cardinalTickStrokePx else diagonalTickStrokePx,
        )
    }
}
