package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Internal CVD-aware status color solver backing [ColorContrast.solveCvdStatusTriad],
 * [ColorContrast.solveCvdInfoColor], and [ColorContrast.isCvdStatusPairDistinct].
 */
internal object ColorContrastCvdSolver {

    internal fun exactHueDegrees(color: Color): Double? {
        val r = color.red.coerceIn(0f, 1f).toDouble()
        val g = color.green.coerceIn(0f, 1f).toDouble()
        val b = color.blue.coerceIn(0f, 1f).toDouble()
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        if (delta < 0.02) return null
        val raw = when (maxC) {
            r -> 60.0 * (((g - b) / delta) % 6.0)
            g -> 60.0 * (((b - r) / delta) + 2.0)
            else -> 60.0 * (((r - g) / delta) + 4.0)
        }
        return (raw + 360.0) % 360.0
    }

    internal fun isDistinctByExactHueOrLuminance(
        a: Color,
        b: Color,
        minHueDeg: Int,
        minLumRatio: Double,
    ): Boolean {
        if (a == b) return false
        if (ColorContrast.contrastRatio(a, b) >= minLumRatio) return true
        val hueA = exactHueDegrees(a)
        val hueB = exactHueDegrees(b)
        if (hueA == null || hueB == null) {
            return (hueA == null) != (hueB == null) && max(ColorContrast.toHsl(a).s, ColorContrast.toHsl(b).s) >= 0.25
        }
        val diff = abs(hueA - hueB).let { if (it > 180.0) 360.0 - it else it }
        return diff >= minHueDeg.toDouble()
    }

    internal fun simulatedRgbDistance(
        a: Color,
        b: Color,
        mode: ColorVisionMode,
    ): Double {
        val simA = ColorVisionPalette.simulateCvd(a.copy(alpha = 1f), mode)
        val simB = ColorVisionPalette.simulateCvd(b.copy(alpha = 1f), mode)
        return srgbDistance(simA, simB)
    }

    private fun srgbDistance(a: Color, b: Color): Double {
        val dr = (a.red - b.red).toDouble()
        val dg = (a.green - b.green).toDouble()
        val db = (a.blue - b.blue).toDouble()
        return sqrt(dr * dr + dg * dg + db * db)
    }

    private fun isPureNeutral(color: Color): Boolean {
        val isWhite = color.red >= 0.996f && color.green >= 0.996f && color.blue >= 0.996f
        val isBlack = color.red <= 0.004f && color.green <= 0.004f && color.blue <= 0.004f
        return isWhite || isBlack
    }

    internal fun isCvdStatusPairDistinct(
        a: Color,
        b: Color,
        mode: ColorVisionMode,
        minHueDeg: Int = ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG,
        minLumRatio: Double = ColorContrast.STATUS_LUMINANCE_FALLBACK_RATIO,
        minSimRgbDist: Double = ColorContrast.CVD_STATUS_MIN_SIM_RGB_DISTANCE,
    ): Boolean {
        val opaqueA = a.copy(alpha = 1f)
        val opaqueB = b.copy(alpha = 1f)
        if (opaqueA == opaqueB) return false
        val simA = ColorVisionPalette.simulateCvd(opaqueA, mode)
        val simB = ColorVisionPalette.simulateCvd(opaqueB, mode)
        return srgbDistance(simA, simB) >= minSimRgbDist &&
            isDistinctByExactHueOrLuminance(simA, simB, minHueDeg, minLumRatio)
    }

    /**
     * Chroma-preserving HSL lightness clamp for active CVD modes: searches lightness at preserved
     * or boosted saturation before reducing saturation, and never collapses to pure `#FFFFFF` or
     * `#000000`. Returns `null` if no non-neutral candidate at [fg]'s hue meets [minRatio] against
     * every background in [backgrounds].
     */
    private fun clampCvdColor(
        fg: Color,
        backgrounds: List<Color>,
        minRatio: Double,
    ): Color? {
        val opaqueFg = fg.copy(alpha = 1f)
        if (backgrounds.isEmpty()) return opaqueFg
        if (!isPureNeutral(opaqueFg) && backgrounds.all { ColorContrast.contrastRatio(opaqueFg, it) >= minRatio }) {
            return opaqueFg
        }
        val hsl = ColorContrast.toHsl(opaqueFg)
        val avgLum = backgrounds.sumOf { ColorContrast.relativeLuminance(it) } / backgrounds.size.toDouble()
        val preferLight = avgLum < 0.35
        val saturations = doubleArrayOf(1.0, max(hsl.s, 0.85), hsl.s, max(0.45, hsl.s * 0.7))
        for (sat in saturations) {
            var best: Color? = null
            if (preferLight) {
                val hiColor = ColorContrast.fromHsl(hsl.h.toDouble(), sat, 0.97)
                if (!isPureNeutral(hiColor) && backgrounds.all { ColorContrast.contrastRatio(hiColor, it) >= minRatio }) {
                    var lo = hsl.l.coerceIn(0.02, 0.97)
                    var hi = 0.97
                    best = hiColor
                    repeat(14) {
                        val mid = (lo + hi) * 0.5
                        val candidate = ColorContrast.fromHsl(hsl.h.toDouble(), sat, mid)
                        if (!isPureNeutral(candidate) && backgrounds.all { ColorContrast.contrastRatio(candidate, it) >= minRatio }) {
                            best = candidate
                            hi = mid
                        } else {
                            lo = mid
                        }
                    }
                }
            } else {
                val loColor = ColorContrast.fromHsl(hsl.h.toDouble(), sat, 0.02)
                if (!isPureNeutral(loColor) && backgrounds.all { ColorContrast.contrastRatio(loColor, it) >= minRatio }) {
                    var lo = 0.02
                    var hi = hsl.l.coerceIn(0.02, 0.97)
                    best = loColor
                    repeat(14) {
                        val mid = (lo + hi) * 0.5
                        val candidate = ColorContrast.fromHsl(hsl.h.toDouble(), sat, mid)
                        if (!isPureNeutral(candidate) && backgrounds.all { ColorContrast.contrastRatio(candidate, it) >= minRatio }) {
                            best = candidate
                            lo = mid
                        } else {
                            hi = mid
                        }
                    }
                }
            }
            if (best != null) return best
        }
        return null
    }

    private fun buildCvdRoleCandidates(
        anchor: Color,
        roleHues: IntArray,
        backgrounds: List<Color>,
        primaryBackgrounds: List<Color>,
        floor: Double,
        primaryFloor: Double,
        mode: ColorVisionMode,
        includeTintedBridge: Boolean,
        maxCandidates: Int = 24,
    ): List<Pair<Color, Color>> {
        val rawCandidates = ArrayList<Pair<Color, Color>>(32)
        val seen = HashSet<Color>()
        fun addCandidate(candidate: Color?) {
            if (candidate == null || isPureNeutral(candidate) || !seen.add(candidate)) return
            if (
                backgrounds.all { ColorContrast.contrastRatio(candidate, it) >= floor } &&
                primaryBackgrounds.all { ColorContrast.contrastRatio(candidate, it) >= primaryFloor }
            ) {
                rawCandidates.add(candidate to ColorVisionPalette.simulateCvd(candidate, mode))
            }
        }

        addCandidate(clampCvdColor(anchor, backgrounds, floor))
        val avgLum = backgrounds.sumOf { ColorContrast.relativeLuminance(it) } / backgrounds.size.toDouble()
        val preferLight = avgLum < 0.35
        val lightnessLevels = if (preferLight) {
            doubleArrayOf(0.52, 0.64, 0.76, 0.85, 0.91, 0.95)
        } else {
            doubleArrayOf(0.32, 0.24, 0.16, 0.10, 0.05)
        }
        val seedL = if (preferLight) 0.50 else 0.28
        for (h in roleHues) {
            addCandidate(clampCvdColor(ColorContrast.fromHsl(h.toDouble(), 1.0, seedL), backgrounds, floor))
            for (l in lightnessLevels) {
                addCandidate(ColorContrast.fromHsl(h.toDouble(), 1.0, l))
                addCandidate(ColorContrast.fromHsl(h.toDouble(), 0.75, l))
            }
        }
        if (includeTintedBridge) {
            val anchorHue = ColorContrast.toHsl(anchor).h.toDouble()
            val bridgeLevels = if (preferLight) {
                doubleArrayOf(0.95, 0.93, 0.90)
            } else {
                doubleArrayOf(0.12, 0.08, 0.05)
            }
            for (l in bridgeLevels) {
                addCandidate(ColorContrast.fromHsl(anchorHue, 0.12, l))
                addCandidate(ColorContrast.fromHsl(anchorHue, 0.04, l))
                addCandidate(ColorContrast.fromHsl(350.0, 0.08, l))
            }
        }

        val diverse = ArrayList<Pair<Color, Color>>(maxCandidates)
        for (item in rawCandidates) {
            if (diverse.all { srgbDistance(item.second, it.second) >= 0.05 }) {
                diverse.add(item)
                if (diverse.size >= maxCandidates) break
            }
        }
        return diverse
    }

    /**
     * Progressive contrast floor schedule shared by [solveCvdStatusTriad], [solveCvdInfoColor],
     * and [solveCvdOkWarnInfoWithFixedError]:
     * 1. Full requested floor (4.5 standard, 7.0 high-contrast) against all backgrounds.
     * 2. For high-contrast (7.0), step down to 4.5 (WCAG AA text) against all backgrounds only
     *    when 7.0 has no non-neutral feasible gamut (e.g. bright outlier surfaces at L=0.10).
     * 3. For extreme outlier surfaces where 4.5 against surfaceBright restricts the gamut to
     *    a 1D dichromatic line (e.g. emerald), step down outlier surfaces to 3.0 while still
     *    enforcing >= 4.5:1 against primary surfaces (bg, surf, surfDefault, surf2).
     */
    private fun buildCvdFloorSchedule(minRatio: Double): List<Pair<Double, Double>> {
        val aaTextFloor = ColorContrast.textFloor(highContrast = false)
        val aaChromeFloor = ColorContrast.chromeFloor(highContrast = false)
        val floorSchedule = ArrayList<Pair<Double, Double>>(10)
        floorSchedule.add(minRatio to minRatio)
        if (minRatio > aaTextFloor) {
            for (step in doubleArrayOf(6.5, 6.0, 5.5, 5.0, aaTextFloor)) {
                floorSchedule.add(step to step)
            }
        }
        for (step in doubleArrayOf(4.0, 3.5, aaChromeFloor)) {
            if (step < minRatio) {
                floorSchedule.add(step to aaTextFloor)
            }
        }
        return floorSchedule
    }

    internal fun solveCvdStatusTriad(
        rawOk: Color,
        rawWarn: Color,
        rawError: Color,
        backgrounds: List<Color>,
        minRatio: Double,
        mode: ColorVisionMode,
        primary: Color?,
        fixedError: Color?,
        minSimRgbDist: Double,
    ): CvdStatusTriad {
        val opaqueOk = rawOk.copy(alpha = 1f)
        val opaqueWarn = rawWarn.copy(alpha = 1f)
        val opaqueErr = (fixedError ?: rawError).copy(alpha = 1f)
        if (!mode.isActive || backgrounds.isEmpty()) {
            val bgs = backgrounds.map { it.copy(alpha = 1f) }
            return CvdStatusTriad(
                ok = ColorContrast.ensureMinContrastAgainstAll(opaqueOk, bgs, minRatio),
                warn = ColorContrast.ensureMinContrastAgainstAll(opaqueWarn, bgs, minRatio),
                error = fixedError?.copy(alpha = 1f) ?: ColorContrast.ensureMinContrastAgainstAll(opaqueErr, bgs, minRatio),
            )
        }

        val bgs = backgrounds.map { it.copy(alpha = 1f) }
        val primaryBgs = bgs.take(4)
        val simPrimary = primary?.let { ColorVisionPalette.simulateCvd(it.copy(alpha = 1f), mode) }

        fun pairDistinct(simA: Color, simB: Color, minHueDeg: Int): Boolean = srgbDistance(simA, simB) >= minSimRgbDist &&
            isDistinctByExactHueOrLuminance(simA, simB, minHueDeg, ColorContrast.STATUS_LUMINANCE_FALLBACK_RATIO)

        // Fast path: chroma-preserving clamp at full minRatio without shifting hues.
        val fastOk = clampCvdColor(opaqueOk, bgs, minRatio)
        val fastWarn = clampCvdColor(opaqueWarn, bgs, minRatio)
        val fastErr = fixedError?.copy(alpha = 1f) ?: clampCvdColor(opaqueErr, bgs, minRatio)
        if (fastOk != null && fastWarn != null && fastErr != null) {
            val simOk = ColorVisionPalette.simulateCvd(fastOk, mode)
            val simWarn = ColorVisionPalette.simulateCvd(fastWarn, mode)
            val simErr = ColorVisionPalette.simulateCvd(fastErr, mode)
            val primaryOk = simPrimary == null ||
                isDistinctByExactHueOrLuminance(
                    simErr,
                    simPrimary,
                    ColorContrast.STATUS_ERR_PRIMARY_MIN_HUE_DEG,
                    ColorContrast.STATUS_LUMINANCE_FALLBACK_RATIO,
                )
            if (
                primaryOk &&
                pairDistinct(simOk, simErr, ColorContrast.STATUS_OK_ERR_MIN_HUE_DEG) &&
                pairDistinct(simWarn, simErr, ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG) &&
                pairDistinct(simOk, simWarn, ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG)
            ) {
                return CvdStatusTriad(ok = fastOk, warn = fastWarn, error = fastErr)
            }
        }

        val okHues = when (mode) {
            ColorVisionMode.TRITANOPIA -> intArrayOf(175, 185, 165, 195, 210)
            else -> intArrayOf(205, 190, 180, 220, 235)
        }
        val warnHues = when (mode) {
            ColorVisionMode.TRITANOPIA -> intArrayOf(56, 64, 46, 85, 120, 280)
            else -> intArrayOf(56, 62, 72, 48, 84)
        }
        val errHues = when (mode) {
            ColorVisionMode.TRITANOPIA -> intArrayOf(352, 6, 338, 18, 315, 120, 145)
            else -> intArrayOf(12, 345, 330, 88, 120, 155, 290)
        }

        val simRawOk = ColorVisionPalette.simulateCvd(opaqueOk, mode)
        val simRawWarn = ColorVisionPalette.simulateCvd(opaqueWarn, mode)
        val simRawErr = ColorVisionPalette.simulateCvd(opaqueErr, mode)

        val floorSchedule = buildCvdFloorSchedule(minRatio)

        val fixedErrList = fixedError?.let {
            val e = it.copy(alpha = 1f)
            listOf(e to ColorVisionPalette.simulateCvd(e, mode))
        }

        for ((floor, primaryFloor) in floorSchedule) {
            val okCandidates = buildCvdRoleCandidates(
                anchor = opaqueOk,
                roleHues = okHues,
                backgrounds = bgs,
                primaryBackgrounds = primaryBgs,
                floor = floor,
                primaryFloor = primaryFloor,
                mode = mode,
                includeTintedBridge = false,
            )
            val warnCandidates = buildCvdRoleCandidates(
                anchor = opaqueWarn,
                roleHues = warnHues,
                backgrounds = bgs,
                primaryBackgrounds = primaryBgs,
                floor = floor,
                primaryFloor = primaryFloor,
                mode = mode,
                includeTintedBridge = true,
            )
            val errCandidates = fixedErrList ?: buildCvdRoleCandidates(
                anchor = opaqueErr,
                roleHues = errHues,
                backgrounds = bgs,
                primaryBackgrounds = primaryBgs,
                floor = floor,
                primaryFloor = primaryFloor,
                mode = mode,
                includeTintedBridge = true,
            )
            if (okCandidates.isEmpty() || warnCandidates.isEmpty() || errCandidates.isEmpty()) {
                continue
            }

            var bestTriad: CvdStatusTriad? = null
            var bestScore = Double.NEGATIVE_INFINITY
            for ((okColor, simOk) in okCandidates) {
                for ((errColor, simErr) in errCandidates) {
                    if (!pairDistinct(simOk, simErr, ColorContrast.STATUS_OK_ERR_MIN_HUE_DEG)) continue
                    val distOkErr = srgbDistance(simOk, simErr)
                    val primaryBonus = if (
                        simPrimary != null &&
                        isDistinctByExactHueOrLuminance(
                            simErr,
                            simPrimary,
                            ColorContrast.STATUS_ERR_PRIMARY_MIN_HUE_DEG,
                            ColorContrast.STATUS_LUMINANCE_FALLBACK_RATIO,
                        )
                    ) {
                        0.05
                    } else {
                        0.0
                    }
                    for ((warnColor, simWarn) in warnCandidates) {
                        if (
                            !pairDistinct(simWarn, simErr, ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG) ||
                            !pairDistinct(simOk, simWarn, ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG)
                        ) {
                            continue
                        }
                        val minPairDist = min(
                            distOkErr,
                            min(srgbDistance(simWarn, simErr), srgbDistance(simOk, simWarn)),
                        )
                        val anchorDrift = srgbDistance(simOk, simRawOk) +
                            srgbDistance(simWarn, simRawWarn) +
                            srgbDistance(simErr, simRawErr)
                        val score = minPairDist - 0.06 * anchorDrift + primaryBonus
                        if (score > bestScore) {
                            bestScore = score
                            bestTriad = CvdStatusTriad(ok = okColor, warn = warnColor, error = errColor)
                        }
                    }
                }
            }
            if (bestTriad != null) return bestTriad
        }

        // Ultimate fallback (should be unreachable for any valid palette): chroma-preserving clamp.
        return CvdStatusTriad(
            ok = fastOk ?: ColorContrast.ensureMinContrastAgainstAll(opaqueOk, bgs, minRatio),
            warn = fastWarn ?: ColorContrast.ensureMinContrastAgainstAll(opaqueWarn, bgs, minRatio),
            error = fastErr ?: ColorContrast.ensureMinContrastAgainstAll(opaqueErr, bgs, minRatio),
        )
    }

    internal fun solveCvdInfoColor(
        rawInfo: Color,
        ok: Color,
        warn: Color,
        error: Color,
        backgrounds: List<Color>,
        minRatio: Double,
        mode: ColorVisionMode,
        minSimRgbDist: Double,
    ): Color {
        val opaqueInfo = rawInfo.copy(alpha = 1f)
        if (!mode.isActive || backgrounds.isEmpty()) {
            return ColorContrast.ensureMinContrastAgainstAll(opaqueInfo, backgrounds.map { it.copy(alpha = 1f) }, minRatio)
        }

        val bgs = backgrounds.map { it.copy(alpha = 1f) }
        val primaryBgs = bgs.take(4)
        val opaqueOk = ok.copy(alpha = 1f)
        val opaqueWarn = warn.copy(alpha = 1f)
        val opaqueErr = error.copy(alpha = 1f)
        val simOk = ColorVisionPalette.simulateCvd(opaqueOk, mode)
        val simWarn = ColorVisionPalette.simulateCvd(opaqueWarn, mode)
        val simErr = ColorVisionPalette.simulateCvd(opaqueErr, mode)
        val simRawInfo = ColorVisionPalette.simulateCvd(opaqueInfo, mode)

        fun pairDistinct(simA: Color, simB: Color): Boolean = srgbDistance(simA, simB) >= minSimRgbDist &&
            isDistinctByExactHueOrLuminance(
                simA,
                simB,
                ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG,
                ColorContrast.STATUS_LUMINANCE_FALLBACK_RATIO,
            )

        fun isDistinctFromTriad(candidate: Color, simCandidate: Color): Boolean = candidate != opaqueOk &&
            candidate != opaqueWarn &&
            candidate != opaqueErr &&
            pairDistinct(simCandidate, simOk) &&
            pairDistinct(simCandidate, simWarn) &&
            pairDistinct(simCandidate, simErr)

        // Fast path: chroma-preserving clamp at full minRatio without shifting hue.
        val fastInfo = clampCvdColor(opaqueInfo, bgs, minRatio)
        if (fastInfo != null) {
            val simFastInfo = ColorVisionPalette.simulateCvd(fastInfo, mode)
            if (isDistinctFromTriad(fastInfo, simFastInfo)) {
                return fastInfo
            }
        }

        val infoHues = when (mode) {
            ColorVisionMode.TRITANOPIA -> intArrayOf(250, 265, 285, 235, 305, 195, 150, 115, 30)
            else -> intArrayOf(260, 280, 245, 300, 225, 325, 190, 160, 95, 25)
        }
        val avgLum = bgs.sumOf { ColorContrast.relativeLuminance(it) } / bgs.size.toDouble()
        val preferLight = avgLum < 0.35
        val fallbackSats = doubleArrayOf(0.95, 0.70, 0.45, 0.25, 0.12, 0.05)
        val fallbackLights = if (preferLight) {
            doubleArrayOf(0.55, 0.65, 0.74, 0.82, 0.89, 0.94, 0.97, 0.985)
        } else {
            doubleArrayOf(0.45, 0.35, 0.25, 0.17, 0.10, 0.05, 0.025, 0.015)
        }

        val floorSchedule = buildCvdFloorSchedule(minRatio)
        for ((floor, primaryFloor) in floorSchedule) {
            val infoCandidates = buildCvdRoleCandidates(
                anchor = opaqueInfo,
                roleHues = infoHues,
                backgrounds = bgs,
                primaryBackgrounds = primaryBgs,
                floor = floor,
                primaryFloor = primaryFloor,
                mode = mode,
                includeTintedBridge = true,
                maxCandidates = 48,
            )

            var bestInfo: Color? = null
            var bestScore = Double.NEGATIVE_INFINITY
            fun considerCandidate(infoColor: Color, simInfo: Color) {
                if (!isDistinctFromTriad(infoColor, simInfo)) return
                val minPairDist = min(
                    srgbDistance(simInfo, simOk),
                    min(srgbDistance(simInfo, simWarn), srgbDistance(simInfo, simErr)),
                )
                val anchorDrift = srgbDistance(simInfo, simRawInfo)
                val score = minPairDist - 0.06 * anchorDrift
                if (score > bestScore) {
                    bestScore = score
                    bestInfo = infoColor
                }
            }

            for ((infoColor, simInfo) in infoCandidates) {
                considerCandidate(infoColor, simInfo)
            }
            bestInfo?.let { return it }

            // Tight-gamut fallback (e.g. emerald or 7.0:1 high-contrast surfaces): sweep
            // intermediate saturations and near-boundary lightnesses without pure neutrals.
            for (h in 0 until 360 step 15) {
                for (s in fallbackSats) {
                    for (l in fallbackLights) {
                        val candidate = ColorContrast.fromHsl(h.toDouble(), s, l)
                        if (isPureNeutral(candidate)) continue
                        if (
                            bgs.all { ColorContrast.contrastRatio(candidate, it) >= floor } &&
                            primaryBgs.all { ColorContrast.contrastRatio(candidate, it) >= primaryFloor }
                        ) {
                            considerCandidate(candidate, ColorVisionPalette.simulateCvd(candidate, mode))
                        }
                    }
                }
            }
            bestInfo?.let { return it }
        }

        // Ultimate fallback (should be unreachable for any valid palette): chroma-preserving clamp.
        return fastInfo ?: ColorContrast.ensureMinContrastAgainstAll(opaqueInfo, bgs, minRatio)
    }

    /**
     * Resolves `(ok, warn, info)` for an active [mode] against [resolvedError], keeping
     * [resolvedError] unchanged. Uses [solveCvdStatusTriad] + [solveCvdInfoColor] on the standard
     * path and falls back to [solveCvdOkWarnInfoWithFixedError] only on ultra-tight surfaces
     * (such as `emerald` under Protanopia/Deuteranopia) where the initial `(ok, warn)` leaves no
     * feasible 4th color in sRGB.
     */
    internal fun resolveCvdExtraStatusColors(
        rawOk: Color,
        rawWarn: Color,
        rawErr: Color,
        rawInfo: Color,
        resolvedPrimary: Color,
        resolvedError: Color,
        backgrounds: List<Color>,
        minRatio: Double,
        mode: ColorVisionMode,
    ): Triple<Color, Color, Color> {
        val jointTriad = ColorContrast.solveCvdStatusTriad(
            rawOk = rawOk,
            rawWarn = rawWarn,
            rawError = rawErr,
            backgrounds = backgrounds,
            minRatio = minRatio,
            mode = mode,
            primary = resolvedPrimary,
        )
        val triad = if (jointTriad.error == resolvedError) {
            jointTriad
        } else {
            ColorContrast.solveCvdStatusTriad(
                rawOk = rawOk,
                rawWarn = rawWarn,
                rawError = rawErr,
                backgrounds = backgrounds,
                minRatio = minRatio,
                mode = mode,
                primary = resolvedPrimary,
                fixedError = resolvedError,
            )
        }
        val solvedInfo = ColorContrast.solveCvdInfoColor(
            rawInfo = rawInfo,
            ok = triad.ok,
            warn = triad.warn,
            error = resolvedError,
            backgrounds = backgrounds,
            minRatio = minRatio,
            mode = mode,
        )
        val infoDistinct = isCvdStatusPairDistinct(solvedInfo, triad.ok, mode) &&
            isCvdStatusPairDistinct(solvedInfo, triad.warn, mode) &&
            isCvdStatusPairDistinct(solvedInfo, resolvedError, mode)
        if (infoDistinct) {
            return Triple(triad.ok, triad.warn, solvedInfo)
        }
        return solveCvdOkWarnInfoWithFixedError(
            rawOk = rawOk,
            rawWarn = rawWarn,
            rawInfo = rawInfo,
            fixedError = resolvedError,
            backgrounds = backgrounds,
            minRatio = minRatio,
            mode = mode,
        ) ?: Triple(triad.ok, triad.warn, solvedInfo)
    }

    private fun solveCvdOkWarnInfoWithFixedError(
        rawOk: Color,
        rawWarn: Color,
        rawInfo: Color,
        fixedError: Color,
        backgrounds: List<Color>,
        minRatio: Double,
        mode: ColorVisionMode,
        minSimRgbDist: Double = ColorContrast.CVD_STATUS_MIN_SIM_RGB_DISTANCE,
    ): Triple<Color, Color, Color>? {
        if (!mode.isActive || backgrounds.isEmpty()) return null

        val bgs = backgrounds.map { it.copy(alpha = 1f) }
        val primaryBgs = bgs.take(4)
        val opaqueErr = fixedError.copy(alpha = 1f)
        val simErr = ColorVisionPalette.simulateCvd(opaqueErr, mode)
        val simRawOk = ColorVisionPalette.simulateCvd(rawOk.copy(alpha = 1f), mode)
        val simRawWarn = ColorVisionPalette.simulateCvd(rawWarn.copy(alpha = 1f), mode)
        val simRawInfo = ColorVisionPalette.simulateCvd(rawInfo.copy(alpha = 1f), mode)

        fun pairDistinct(simA: Color, simB: Color, minHueDeg: Int): Boolean = srgbDistance(simA, simB) >= minSimRgbDist &&
            isDistinctByExactHueOrLuminance(simA, simB, minHueDeg, ColorContrast.STATUS_LUMINANCE_FALLBACK_RATIO)

        val channelSteps = intArrayOf(0, 48, 96, 136, 160, 176, 192, 208, 228, 240, 248, 255)
        val floorSchedule = buildCvdFloorSchedule(minRatio)

        for ((floor, primaryFloor) in floorSchedule) {
            val rawCandidates = ArrayList<Pair<Color, Color>>(64)
            for (r in channelSteps) {
                for (g in channelSteps) {
                    for (b in channelSteps) {
                        val candidate = Color(red = r / 255f, green = g / 255f, blue = b / 255f, alpha = 1f)
                        if (isPureNeutral(candidate) || candidate == opaqueErr) continue
                        if (
                            bgs.all { ColorContrast.contrastRatio(candidate, it) >= floor } &&
                            primaryBgs.all { ColorContrast.contrastRatio(candidate, it) >= primaryFloor }
                        ) {
                            val sim = ColorVisionPalette.simulateCvd(candidate, mode)
                            if (pairDistinct(sim, simErr, ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG)) {
                                rawCandidates.add(candidate to sim)
                            }
                        }
                    }
                }
            }
            if (rawCandidates.size < 3) continue

            // Deduplicate neutral, warm-hue, and cool-hue candidates separately so neither
            // near-neutral bridges nor narrow blue/yellow bands crowd each other out.
            fun pickDiverse(source: List<Pair<Color, Color>>, limit: Int): List<Pair<Color, Color>> {
                val ordered = source.sortedBy { ColorContrast.relativeLuminance(it.second) }
                val picked = ArrayList<Pair<Color, Color>>(limit)
                var left = 0
                var right = ordered.lastIndex
                while (left <= right && picked.size < limit) {
                    val item = if ((left + (ordered.lastIndex - right)) % 2 == 0) ordered[left++] else ordered[right--]
                    if (picked.all { srgbDistance(item.second, it.second) >= 0.015 }) {
                        picked.add(item)
                    }
                }
                return picked
            }
            val neutralRaw = ArrayList<Pair<Color, Color>>()
            val warmRaw = ArrayList<Pair<Color, Color>>()
            val coolRaw = ArrayList<Pair<Color, Color>>()
            for (item in rawCandidates) {
                val hue = exactHueDegrees(item.second)
                when {
                    hue == null -> neutralRaw.add(item)
                    hue < 180.0 -> warmRaw.add(item)
                    else -> coolRaw.add(item)
                }
            }
            val diverse = ArrayList<Pair<Color, Color>>(120)
            diverse.addAll(pickDiverse(neutralRaw, 24))
            diverse.addAll(pickDiverse(warmRaw, 48))
            diverse.addAll(pickDiverse(coolRaw, 48))
            if (diverse.size < 3) continue

            var bestTriple: Triple<Color, Color, Color>? = null
            var bestScore = Double.NEGATIVE_INFINITY
            val n = diverse.size
            for (i in 0 until n) {
                val (c1, s1) = diverse[i]
                val d1e = srgbDistance(s1, simErr)
                for (j in i + 1 until n) {
                    val (c2, s2) = diverse[j]
                    if (c1 == c2 || !pairDistinct(s1, s2, ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG)) continue
                    val d12 = srgbDistance(s1, s2)
                    val d2e = srgbDistance(s2, simErr)
                    for (k in j + 1 until n) {
                        val (c3, s3) = diverse[k]
                        if (
                            c3 == c1 ||
                            c3 == c2 ||
                            !pairDistinct(s1, s3, ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG) ||
                            !pairDistinct(s2, s3, ColorContrast.STATUS_WARN_PAIR_MIN_HUE_DEG)
                        ) {
                            continue
                        }
                        val minDist = minOf(d1e, d2e, srgbDistance(s3, simErr), d12, srgbDistance(s1, s3), srgbDistance(s2, s3))
                        val perms = arrayOf(
                            Triple(diverse[i], diverse[j], diverse[k]),
                            Triple(diverse[i], diverse[k], diverse[j]),
                            Triple(diverse[j], diverse[i], diverse[k]),
                            Triple(diverse[j], diverse[k], diverse[i]),
                            Triple(diverse[k], diverse[i], diverse[j]),
                            Triple(diverse[k], diverse[j], diverse[i]),
                        )
                        for ((pOk, pWarn, pInfo) in perms) {
                            if (!pairDistinct(pOk.second, simErr, ColorContrast.STATUS_OK_ERR_MIN_HUE_DEG)) continue
                            val drift = srgbDistance(pOk.second, simRawOk) +
                                srgbDistance(pWarn.second, simRawWarn) +
                                srgbDistance(pInfo.second, simRawInfo)
                            val score = minDist - 0.06 * drift
                            if (score > bestScore) {
                                bestScore = score
                                bestTriple = Triple(pOk.first, pWarn.first, pInfo.first)
                            }
                        }
                    }
                }
            }
            if (bestTriple != null) return bestTriple
        }
        return null
    }
}
