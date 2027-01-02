package app.linkpoint.viewer

import app.linkpoint.core.benchmark.CanonicalWorkloads
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

/**
 * Behavioral JVM unit tests for [ThermalStabilityReport], [LiveThermalSoakReport], and
 * [ThermalPresetCoordinationSummary] verifying RFC 8259 JSON serialization and every required
 * contract field expected by `tools/ci/verify_thermal_stability_report.py`.
 */
class ThermalStabilityReportsTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(30)

    @Test
    fun thermalStabilityReportSerializesAllRequiredHardwareSoakFieldsIncludingUsedSoftwareGlFallback() {
        val contract = CanonicalWorkloads.contractFor(CanonicalWorkloads.TELEPORT_CHURN_ID)
        val report = ThermalStabilityReport(
            schemaVersion = 1,
            suiteName = "ThermalStabilityInstrumentationTest",
            backend = "filament-vulkan",
            activeGraphicsApi = "VULKAN",
            deviceSdkInt = 34,
            deviceTier = "HIGH_END",
            executionProfile = ThermalSoakExecutionConfig.EXECUTION_PROFILE_PHYSICAL_DEVICE,
            soakClassification = ThermalSoakExecutionConfig.SOAK_CLASSIFICATION_HARDWARE,
            usedSoftwareGlFallback = false,
            workloadContract = contract,
            thermalOverrideActive = true,
            viewportWidthPx = 1080,
            viewportHeightPx = 2400,
            pacingGateMode = ThermalSoakExecutionConfig.PACING_GATE_PHYSICAL_STRICT,
            enforceStrictHardwarePacingGate = true,
            isSoftwareEmulator = false,
            textureSizePx = 256,
            textureDimensionsPx = listOf(256, 512),
            phaseSampleCount = ThermalSoakExecutionConfig.HARDWARE_SAMPLES_PER_PHASE,
            phaseSampleIntervalMs = ThermalSoakExecutionConfig.HARDWARE_PHASE_SAMPLE_INTERVAL_MS,
            phaseSamplingWindowMs = (ThermalSoakExecutionConfig.HARDWARE_SAMPLES_PER_PHASE - 1L) *
                ThermalSoakExecutionConfig.HARDWARE_PHASE_SAMPLE_INTERVAL_MS,
            phases = listOf(
                samplePhase(
                    phase = "nominal",
                    budgetTier = "FULL",
                    pressure = "NONE",
                    headroom = 0.25f,
                    headroomTier = "NORMAL",
                    preferPowerEfficiency = false,
                ),
                samplePhase(
                    phase = "elevated",
                    budgetTier = "BALANCED",
                    pressure = "ELEVATED",
                    headroom = 0.82f,
                    headroomTier = "PRE_THROTTLE",
                    preferPowerEfficiency = true,
                ),
                samplePhase(
                    phase = "throttling",
                    budgetTier = "CONSERVE",
                    pressure = "THROTTLING",
                    headroom = null,
                    headroomTier = "THROTTLED",
                    preferPowerEfficiency = true,
                ),
                samplePhase(
                    phase = "recovery",
                    budgetTier = "FULL",
                    pressure = "NONE",
                    headroom = 0.20f,
                    headroomTier = "NORMAL",
                    preferPowerEfficiency = false,
                ),
            ),
            oscillationCount = 4,
            maxAllowedOscillations = 4,
            governorRamp = GovernorRampSummary(
                provenance = "live_renderer",
                tierTransitions = listOf("FULL", "BALANCED", "CONSERVE", "BALANCED", "FULL"),
                oscillationCount = 4,
                sawFullToBalanced = true,
                sawBalancedToConserve = true,
                sawConserveToBalanced = true,
                sawBalancedToFull = true,
                sawPreferPowerEfficiencyTrue = true,
                sawPreferPowerEfficiencyFalseAfterRecovery = true,
            ),
            thermalPresetCoordination = samplePresetCoordinationSummary(),
            passed = true,
            violations = emptyList(),
        )

        val root = parseJsonObject(report.toJson())
        assertEquals(1L, root["schemaVersion"])
        assertEquals("ThermalStabilityInstrumentationTest", root["suiteName"])
        assertEquals("filament-vulkan", root["backend"])
        assertEquals("VULKAN", root["activeGraphicsApi"])
        assertEquals(34L, root["deviceSdkInt"])
        assertEquals("HIGH_END", root["deviceTier"])
        assertEquals(ThermalSoakExecutionConfig.EXECUTION_PROFILE_PHYSICAL_DEVICE, root["executionProfile"])
        assertEquals(ThermalSoakExecutionConfig.SOAK_CLASSIFICATION_HARDWARE, root["soakClassification"])
        assertEquals(false, root["usedSoftwareGlFallback"])
        assertEquals(true, root["thermalOverrideActive"])
        assertEquals(1080L, root["viewportWidthPx"])
        assertEquals(2400L, root["viewportHeightPx"])
        assertEquals(ThermalSoakExecutionConfig.PACING_GATE_PHYSICAL_STRICT, root["pacingGateMode"])
        assertEquals(true, root["enforceStrictHardwarePacingGate"])
        assertEquals(false, root["isSoftwareEmulator"])
        assertEquals(256L, root["textureSizePx"])
        assertEquals(listOf(256L, 512L), root["textureDimensionsPx"])
        assertEquals(24L, root["phaseSampleCount"])
        assertEquals(500L, root["phaseSampleIntervalMs"])
        assertEquals(11_500L, root["phaseSamplingWindowMs"])
        assertEquals(4L, root["oscillationCount"])
        assertEquals(4L, root["maxAllowedOscillations"])
        assertEquals(true, root["passed"])
        assertEquals(emptyList<Any?>(), root["violations"])

        val wc = asObject(root["workloadContract"])
        assertEquals(contract.manifest, wc["manifest"])
        assertEquals(contract.schemaVersion.toLong(), wc["schemaVersion"])
        assertEquals(contract.tierId, wc["tierId"])
        assertEquals(contract.manifestSha256, wc["manifestSha256"])
        assertEquals(contract.tierFingerprint, wc["tierFingerprint"])

        val phases = asList(root["phases"])
        assertEquals(4, phases.size)
        val throttlingPhase = asObject(phases[2])
        assertEquals("throttling", throttlingPhase["phase"])
        assertTrue(throttlingPhase.containsKey("thermalHeadroom"))
        assertNull(throttlingPhase["thermalHeadroom"])

        val ramp = asObject(root["governorRamp"])
        assertEquals("live_renderer", ramp["provenance"])
        assertEquals(true, ramp["sawBalancedToFull"])

        val preset = asObject(root["thermalPresetCoordination"])
        assertEquals(15_000L, preset["stepDownHoldMs"])
        assertEquals(45_000L, preset["cooldownHoldMs"])
        assertEquals(listOf("BALANCED", "STRICT", "BALANCED"), preset["presetTransitions"])
        assertEquals(2L, preset["oscillationCount"])
    }

    @Test
    fun liveThermalSoakReportSerializesUsedSoftwareGlFallbackAndAllNestedBlocks() {
        val contract = CanonicalWorkloads.contractFor(CanonicalWorkloads.DENSE_PBR_ID)
        val report = LiveThermalSoakReport(
            schemaVersion = 1,
            suiteName = "ThermalStabilityInstrumentationTest",
            mode = "live_sensor_soak",
            thermalOverrideActive = false,
            backend = "gles",
            activeGraphicsApi = "GLES",
            deviceSdkInt = 34,
            deviceTier = "STANDARD",
            executionProfile = ThermalSoakExecutionConfig.EXECUTION_PROFILE_PHYSICAL_DEVICE,
            soakClassification = ThermalSoakExecutionConfig.SOAK_CLASSIFICATION_HARDWARE,
            usedSoftwareGlFallback = false,
            workloadContract = contract,
            viewportWidthPx = 1080,
            viewportHeightPx = 2400,
            workload = LiveThermalSoakWorkload(
                textureSizePx = 256,
                textureDimensionsPx = listOf(256, 512),
                primTexturesPerRegion = 18,
                meshesPerRegion = 40,
                extraAvatarsPerRegion = 0,
                regionCount = 8,
            ),
            durationMs = 180_000L,
            sampleCount = 180,
            teleportsCompleted = 3,
            cameraOrbitSteps = 180,
            thermalTelemetry = LiveThermalSoakThermalTelemetry(
                initialThermalHeadroom = 0.25f,
                finalThermalHeadroom = 0.42f,
                minThermalHeadroom = 0.22f,
                maxThermalHeadroom = 0.48f,
                headroomDelta = 0.17f,
                validHeadroomSampleCount = 180,
                maxOsThermalStatus = 1,
                observedThermalPressures = listOf("NONE"),
                observedHeadroomTiers = listOf("NORMAL"),
                sawPreferPowerEfficiencyTrue = false,
            ),
            framePacing = LiveThermalSoakFramePacing(
                finalEmaFrameTimeMs = 15.5f,
                maxEmaFrameTimeMs = 21.0f,
                meanEmaFrameTimeMs = 14.8f,
                targetFrameTimeMs = 16.67f,
                finalPacingRatio = 0.93f,
                maxAllowedPacingRatio = 2.0f,
                peakPacingRatio = 1.26f,
                maxAllowedPeakPacingRatio = 2.5f,
                jankPercent = 2.5f,
                maxAllowedJankPercent = 25.0f,
                p95Ms = 24.0f,
                maxAllowedP95FrameTimeMs = 55.0f,
                p99Ms = 31.0f,
                maxAllowedP99FrameTimeMs = 85.0f,
                gpuSampleCount = 180,
            ),
            oscillationCount = 0,
            maxAllowedOscillations = 12,
            tierTransitions = listOf("FULL"),
            diagnosticsArtifact = "thermal-live-soak-diagnostics-gles.json",
            passed = true,
            violations = listOf("escaped \"quote\"\nline2"),
        )

        val root = parseJsonObject(report.toJson())
        assertEquals(1L, root["schemaVersion"])
        assertEquals("live_sensor_soak", root["mode"])
        assertEquals(false, root["thermalOverrideActive"])
        assertEquals("gles", root["backend"])
        assertEquals("GLES", root["activeGraphicsApi"])
        assertEquals(ThermalSoakExecutionConfig.SOAK_CLASSIFICATION_HARDWARE, root["soakClassification"])
        assertEquals(false, root["usedSoftwareGlFallback"])
        assertEquals(1080L, root["viewportWidthPx"])
        assertEquals(2400L, root["viewportHeightPx"])
        assertEquals(180_000L, root["durationMs"])
        assertEquals(180L, root["sampleCount"])
        assertEquals(3L, root["teleportsCompleted"])
        assertEquals(180L, root["cameraOrbitSteps"])
        assertEquals(listOf("FULL"), root["tierTransitions"])
        assertEquals(listOf("escaped \"quote\"\nline2"), root["violations"])

        val fallbackReport = report.copy(usedSoftwareGlFallback = true)
        assertEquals(true, parseJsonObject(fallbackReport.toJson())["usedSoftwareGlFallback"])

        val workload = asObject(root["workload"])
        assertEquals(256L, workload["textureSizePx"])
        assertEquals(listOf(256L, 512L), workload["textureDimensionsPx"])
        assertEquals(18L, workload["primTexturesPerRegion"])
        assertEquals(40L, workload["meshesPerRegion"])
        assertEquals(0L, workload["extraAvatarsPerRegion"])
        assertEquals(8L, workload["regionCount"])

        val thermal = asObject(root["thermalTelemetry"])
        assertEquals(180L, thermal["validHeadroomSampleCount"])
        assertEquals(1L, thermal["maxOsThermalStatus"])
        assertEquals(listOf("NONE"), thermal["observedThermalPressures"])
        assertEquals(listOf("NORMAL"), thermal["observedHeadroomTiers"])
        assertFalse(thermal["sawPreferPowerEfficiencyTrue"] as Boolean)

        val pacing = asObject(root["framePacing"])
        assertEquals(15.5, (pacing["finalEmaFrameTimeMs"] as Number).toDouble(), 0.01)
        assertEquals(21.0, (pacing["maxEmaFrameTimeMs"] as Number).toDouble(), 0.01)
        assertEquals(2.0, (pacing["maxAllowedPacingRatio"] as Number).toDouble(), 0.01)
        assertEquals(180L, pacing["gpuSampleCount"])
    }

    @Test
    fun thermalPresetCoordinationSummarySerializesStandaloneReportContract() {
        val summary = samplePresetCoordinationSummary()
        val root = parseJsonObject(summary.toJson())
        assertEquals(15_000L, root["stepDownHoldMs"])
        assertEquals(45_000L, root["cooldownHoldMs"])
        assertEquals(true, root["optInGatingVerified"])
        assertEquals(true, root["briefSpikeRejected"])
        assertEquals(true, root["balancedToStrictVerified"])
        assertEquals(true, root["strictToUltraVerified"])
        assertEquals(true, root["cooldownHoldVerified"])
        assertEquals(true, root["savedWifiPrefsPreserved"])
        assertEquals(listOf("BALANCED", "STRICT", "BALANCED"), root["presetTransitions"])
        assertEquals(2L, root["oscillationCount"])
    }

    private fun samplePhase(
        phase: String,
        budgetTier: String,
        pressure: String,
        headroom: Float?,
        headroomTier: String,
        preferPowerEfficiency: Boolean,
    ): ThermalPhaseSummary = ThermalPhaseSummary(
        phase = phase,
        budgetTier = budgetTier,
        emaFrameTimeMs = 14.0f,
        finalEmaFrameTimeMs = 14.0f,
        maxEmaFrameTimeMs = 19.0f,
        targetFrameTimeMs = 16.67f,
        pacingRatio = 0.84f,
        maxAllowedPacingRatio = 1.50f,
        peakPacingRatio = 1.14f,
        maxAllowedPeakPacingRatio = 2.50f,
        maxAllowedJankPercent = 25.0f,
        maxAllowedP95FrameTimeMs = 55.0f,
        pacingBudgetPassed = true,
        sampleCount = 24,
        jankPercent = 2.0f,
        p95Ms = 20.0f,
        p99Ms = 25.0f,
        gpuSampleCount = 24,
        thermalPressure = pressure,
        thermalHeadroom = headroom,
        thermalHeadroomTier = headroomTier,
        effectiveBatterySaver = false,
        androidGameMode = "STANDARD",
        preferPowerEfficiency = preferPowerEfficiency,
        gpuOverloaded = false,
        diagnosticsArtifact = "thermal-stability-diagnostics-filament-vulkan-$phase.json",
        sampledBudgetTiers = List(4) { budgetTier },
    )

    private fun samplePresetCoordinationSummary(): ThermalPresetCoordinationSummary = ThermalPresetCoordinationSummary(
        stepDownHoldMs = 15_000L,
        cooldownHoldMs = 45_000L,
        optInGatingVerified = true,
        briefSpikeRejected = true,
        balancedToStrictVerified = true,
        strictToUltraVerified = true,
        cooldownHoldVerified = true,
        savedWifiPrefsPreserved = true,
        presetTransitions = listOf("BALANCED", "STRICT", "BALANCED"),
        oscillationCount = 2,
    )

    @Suppress("UNCHECKED_CAST")
    private fun asObject(value: Any?): Map<String, Any?> = value as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun asList(value: Any?): List<Any?> = value as List<Any?>

    private fun parseJsonObject(text: String): Map<String, Any?> {
        val parser = StrictJsonParser(text)
        val parsed = parser.parseRoot()
        return asObject(parsed)
    }

    /** Minimal RFC 8259 JSON parser for dependency-free `:world` JVM unit tests. */
    private class StrictJsonParser(private val src: String) {
        private var pos: Int = 0

        fun parseRoot(): Any? {
            skipWhitespace()
            val value = parseValue()
            skipWhitespace()
            check(pos == src.length) { "Unexpected trailing characters at index $pos" }
            return value
        }

        private fun parseValue(): Any? {
            skipWhitespace()
            check(pos < src.length) { "Unexpected end of JSON input" }
            return when (val ch = src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> error("Unexpected token '$ch' at index $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++

                    '}' -> {
                        pos++
                        return map
                    }

                    else -> error("Expected ',' or '}' at index $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                list += parseValue()
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++

                    ']' -> {
                        pos++
                        return list
                    }

                    else -> error("Expected ',' or ']' at index $pos")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()

                    '\\' -> {
                        check(pos < src.length) { "Unterminated escape sequence" }
                        when (val esc = src[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)

                            'b' -> sb.append('\b')

                            'f' -> sb.append('\u000C')

                            'n' -> sb.append('\n')

                            'r' -> sb.append('\r')

                            't' -> sb.append('\t')

                            'u' -> {
                                val hex = src.substring(pos, pos + 4)
                                pos += 4
                                sb.append(hex.toInt(16).toChar())
                            }

                            else -> error("Invalid escape '\\$esc' at index $pos")
                        }
                    }

                    else -> sb.append(ch)
                }
            }
            error("Unterminated string literal")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (peek() == '-') pos++
            while (pos < src.length && src[pos].isDigit()) pos++
            var isFloat = false
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            val token = src.substring(start, pos)
            return if (isFloat) token.toDouble() else token.toLong()
        }

        private fun parseLiteral(expected: String, value: Any?): Any? {
            check(src.startsWith(expected, pos)) { "Expected '$expected' at index $pos" }
            pos += expected.length
            return value
        }

        private fun expect(ch: Char) {
            check(pos < src.length && src[pos] == ch) { "Expected '$ch' at index $pos" }
            pos++
        }

        private fun peek(): Char = if (pos < src.length) src[pos] else '\u0000'

        private fun skipWhitespace() {
            while (pos < src.length && src[pos] in " \t\n\r") pos++
        }
    }
}
