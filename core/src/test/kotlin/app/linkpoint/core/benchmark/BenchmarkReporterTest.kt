package app.linkpoint.core.benchmark

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BenchmarkReporterTest {
    private lateinit var tempDir: File
    private var previousReportDir: String? = null
    private var previousCommitSha: String? = null
    private var previousCommitRef: String? = null

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("benchmark-reporter-test").toFile()
        previousReportDir = System.getProperty(BenchmarkReporter.REPORT_DIR_PROPERTY)
        previousCommitSha = System.getProperty(BenchmarkReporter.COMMIT_SHA_PROPERTY)
        previousCommitRef = System.getProperty(BenchmarkReporter.COMMIT_REF_PROPERTY)
        val _ = System.setProperty(BenchmarkReporter.REPORT_DIR_PROPERTY, tempDir.absolutePath)
        val _ = System.setProperty(BenchmarkReporter.COMMIT_SHA_PROPERTY, "deadbeef1234567890")
        val _ = System.setProperty(BenchmarkReporter.COMMIT_REF_PROPERTY, "main")
        BenchmarkReporter.clearInMemoryState()
    }

    @After
    fun tearDown() {
        BenchmarkReporter.clearInMemoryState()
        restoreProperty(BenchmarkReporter.REPORT_DIR_PROPERTY, previousReportDir)
        restoreProperty(BenchmarkReporter.COMMIT_SHA_PROPERTY, previousCommitSha)
        restoreProperty(BenchmarkReporter.COMMIT_REF_PROPERTY, previousCommitRef)
        val _ = tempDir.deleteRecursively()
    }

    private fun restoreProperty(key: String, value: String?) {
        if (value == null) {
            val _ = System.clearProperty(key)
        } else {
            val _ = System.setProperty(key, value)
        }
    }

    @Test
    fun recordsMultipleMetricsInSameSuiteAsValidJson() {
        BenchmarkReporter.recordSamples(
            suite = "SampleSuiteBenchmarkTest",
            metric = "latency_ms",
            unit = "ms",
            samples = doubleArrayOf(10.0, 2.0, 4.0, 6.0, 8.0, 12.0, 14.0, 16.0, 18.0, 20.0),
        )
        BenchmarkReporter.recordValue(
            suite = "SampleSuiteBenchmarkTest",
            metric = "speedup_ratio",
            unit = "ratio",
            value = 4.5,
            direction = BenchmarkReporter.Direction.HIGHER_IS_BETTER,
        )

        val reportFile = File(tempDir, "SampleSuiteBenchmarkTest.json")
        assertTrue("Expected JSON report file to exist", reportFile.isFile)

        val root = Json.parseToJsonElement(reportFile.readText(Charsets.UTF_8)).jsonObject
        assertEquals(BenchmarkReporter.SCHEMA_VERSION, root["schemaVersion"]!!.jsonPrimitive.int)
        assertEquals("SampleSuiteBenchmarkTest", root["suite"]!!.jsonPrimitive.content)
        val commit = root["commit"]!!.jsonObject
        assertEquals("deadbeef1234567890", commit["sha"]!!.jsonPrimitive.content)
        assertEquals("main", commit["ref"]!!.jsonPrimitive.content)
        assertTrue(commit["timestampUtc"]!!.jsonPrimitive.content.isNotBlank())

        val cases = root["cases"]!!.jsonArray
        assertEquals(2, cases.size)

        val first = cases[0].jsonObject
        assertEquals("latency_ms", first["metric"]!!.jsonPrimitive.content)
        assertEquals("ms", first["unit"]!!.jsonPrimitive.content)
        assertEquals("lower_is_better", first["direction"]!!.jsonPrimitive.content)
        assertEquals(10, first["sampleCount"]!!.jsonPrimitive.int)
        assertEquals(11.0, first["median"]!!.jsonPrimitive.double, 1e-6)
        assertEquals(2.9, first["p05"]!!.jsonPrimitive.double, 1e-6)
        assertEquals(19.1, first["p95"]!!.jsonPrimitive.double, 1e-6)
        assertEquals(2.0, first["min"]!!.jsonPrimitive.double, 1e-6)
        assertEquals(20.0, first["max"]!!.jsonPrimitive.double, 1e-6)

        val second = cases[1].jsonObject
        assertEquals("speedup_ratio", second["metric"]!!.jsonPrimitive.content)
        assertEquals("higher_is_better", second["direction"]!!.jsonPrimitive.content)
        assertEquals(1, second["sampleCount"]!!.jsonPrimitive.int)
        assertEquals(4.5, second["median"]!!.jsonPrimitive.double, 1e-6)
        assertEquals(4.5, second["p05"]!!.jsonPrimitive.double, 1e-6)
        assertEquals(4.5, second["p95"]!!.jsonPrimitive.double, 1e-6)
    }

    @Test
    fun serializesP05ForHigherIsBetterSampleSeries() {
        val samples = DoubleArray(20) { idx -> (idx + 1).toDouble() }
        BenchmarkReporter.recordSamples(
            suite = "SpeedupSuiteBenchmarkTest",
            metric = "cold_speedup",
            unit = "ratio",
            samples = samples,
            direction = BenchmarkReporter.Direction.HIGHER_IS_BETTER,
        )

        val reportFile = File(tempDir, "SpeedupSuiteBenchmarkTest.json")
        assertTrue("Expected JSON report file to exist", reportFile.isFile)
        val root = Json.parseToJsonElement(reportFile.readText(Charsets.UTF_8)).jsonObject
        assertEquals(BenchmarkReporter.SCHEMA_VERSION, root["schemaVersion"]!!.jsonPrimitive.int)
        val rec = root["cases"]!!.jsonArray[0].jsonObject
        assertEquals("higher_is_better", rec["direction"]!!.jsonPrimitive.content)
        assertEquals(20, rec["sampleCount"]!!.jsonPrimitive.int)
        assertEquals(10.5, rec["median"]!!.jsonPrimitive.double, 1e-6)
        // pos = 0.05 * 19 = 0.95 -> 1.0 + 0.95 * (2.0 - 1.0) = 1.95
        assertEquals(1.95, rec["p05"]!!.jsonPrimitive.double, 1e-6)
        // pos = 0.95 * 19 = 18.05 -> 19.0 + 0.05 * (20.0 - 19.0) = 19.05
        assertEquals(19.05, rec["p95"]!!.jsonPrimitive.double, 1e-6)
    }

    @Test
    fun escapesSpecialCharactersInJsonStrings() {
        val escaped = BenchmarkReporter.jsonString("quote \"slash\" \\ line\nbreak\tctrl")
        assertEquals("\"quote \\\"slash\\\" \\\\ line\\nbreak\\tctrl\"", escaped)
    }

    @Test
    fun recordNanosScalesToRequestedUnit() {
        BenchmarkReporter.recordNanos(
            suite = "NanoSuiteBenchmarkTest",
            metric = "op_latency",
            samplesNanos = longArrayOf(1_000_000L, 2_000_000L, 3_000_000L),
            unit = "ms",
        )
        val reportFile = File(tempDir, "NanoSuiteBenchmarkTest.json")
        val root = Json.parseToJsonElement(reportFile.readText(Charsets.UTF_8)).jsonObject
        val first = root["cases"]!!.jsonArray[0].jsonObject
        assertEquals(2.0, first["median"]!!.jsonPrimitive.double, 1e-6)
        assertEquals(2.9, first["p95"]!!.jsonPrimitive.double, 1e-6)
    }

    @Test
    fun computePercentileUsesLinearInterpolationForSmallSampleArrays() {
        // n = 1
        assertEquals(42.0, BenchmarkReporter.computePercentile(doubleArrayOf(42.0), 95), 1e-6)

        // n = 3: pos = 0.95 * 2 = 1.9 -> 2.0 + 0.9 * (3.0 - 2.0) = 2.9
        assertEquals(2.9, BenchmarkReporter.computePercentile(doubleArrayOf(1.0, 2.0, 3.0), 95), 1e-6)

        // n = 10: pos = 0.95 * 9 = 8.55 -> 18.0 + 0.55 * (20.0 - 18.0) = 19.1
        val ten = doubleArrayOf(2.0, 4.0, 6.0, 8.0, 10.0, 12.0, 14.0, 16.0, 18.0, 20.0)
        assertEquals(19.1, BenchmarkReporter.computePercentile(ten, 95), 1e-6)

        // n = 15: pos = 0.95 * 14 = 13.3 -> 14.0 + 0.3 * (15.0 - 14.0) = 14.3
        val fifteen = DoubleArray(15) { (it + 1).toDouble() }
        assertEquals(14.3, BenchmarkReporter.computePercentile(fifteen, 95), 1e-6)

        // Single-sample spike dampening at n = 15: 14 steady samples + 1 outlier
        // pos = 13.3 -> 1.0 + 0.3 * (101.0 - 1.0) = 31.0 (not 101.0)
        val spiked = DoubleArray(15) { idx -> if (idx == 14) 101.0 else 1.0 }
        assertEquals(31.0, BenchmarkReporter.computePercentile(spiked, 95), 1e-6)

        // Boundary percentiles 0 and 100
        assertEquals(1.0, BenchmarkReporter.computePercentile(fifteen, 0), 1e-6)
        assertEquals(15.0, BenchmarkReporter.computePercentile(fifteen, 100), 1e-6)
    }

    @Test
    fun benchmarkBlackholeAccumulatesAllConsumedValues() {
        val blackhole = BenchmarkBlackhole()
        val initial = blackhole.flush()
        blackhole.consume(Any())
        blackhole.consume(null)
        blackhole.consume(42)
        blackhole.consume(123456789L)
        blackhole.consume(3.5f)
        blackhole.consume(2.718281828)
        blackhole.consume(true)
        assertEquals(7L, blackhole.consumedCount)
        val flushed = blackhole.flush()
        assertTrue("Expected blackhole accumulator to change after consuming values", flushed != initial)
    }

    @Test
    fun recordSamplesPreservesNonZeroP95AndMaxWhenOnePassAllocates() {
        BenchmarkReporter.recordSamples(
            suite = "ParticlesBenchmarkTest",
            metric = "steady_state_alloc_bytes_budget_256",
            unit = "bytes",
            samples = listOf(0.0, 0.0, 256.0),
        )

        val reportFile = File(tempDir, "ParticlesBenchmarkTest.json")
        assertTrue("Expected JSON report file to exist", reportFile.isFile)
        val root = Json.parseToJsonElement(reportFile.readText(Charsets.UTF_8)).jsonObject
        val rec = root["cases"]!!.jsonArray[0].jsonObject
        assertEquals(3, rec["sampleCount"]!!.jsonPrimitive.int)
        assertEquals(0.0, rec["min"]!!.jsonPrimitive.double, 1e-6)
        assertEquals(0.0, rec["p05"]!!.jsonPrimitive.double, 1e-6)
        assertEquals(0.0, rec["median"]!!.jsonPrimitive.double, 1e-6)
        // n = 3 sorted [0.0, 0.0, 256.0]: pos = 0.95 * 2 = 1.9 -> 0.0 + 0.9 * (256.0 - 0.0) = 230.4
        assertEquals(230.4, rec["p95"]!!.jsonPrimitive.double, 1e-6)
        assertEquals(256.0, rec["max"]!!.jsonPrimitive.double, 1e-6)
    }

    @Test
    fun allocationHelperPrimesRecordsByteDeltasAndEnforcesBudgetPass() {
        val readings = ArrayDeque<Long>(
            listOf(
                1_000L, // support probe
                1_000L, // priming read after warmup
                2_000L, 2_064L, // pass 0 -> 64B
                2_064L, 2_192L, // pass 1 -> 128B
                2_192L, 2_192L, // pass 2 -> 0B
                2_192L, 2_256L, // pass 3 -> 64B
            ),
        )
        var executedPasses = 0
        val measurement = BenchmarkAllocationHelper.measureAndRecord(
            suite = "AllocHelperSuiteBenchmarkTest",
            metric = "steady_pass_alloc_bytes",
            sampleCount = 4,
            warmupPasses = 2,
            maxAllowedBytes = 128L,
            source = { readings.removeFirst() },
        ) {
            executedPasses++
        }

        assertTrue("Expected non-null measurement when source is supported", measurement != null)
        assertEquals(6, executedPasses) // 2 warmup + 4 measured
        assertTrue("Expected all synthetic readings to be consumed", readings.isEmpty())
        assertEquals(0L, measurement!!.minBytes)
        assertEquals(64.0, measurement.medianBytes, 1e-6)
        assertEquals(128L, measurement.maxBytes)

        val reportFile = File(tempDir, "AllocHelperSuiteBenchmarkTest.json")
        assertTrue("Expected JSON report file to exist", reportFile.isFile)
        val root = Json.parseToJsonElement(reportFile.readText(Charsets.UTF_8)).jsonObject
        val rec = root["cases"]!!.jsonArray[0].jsonObject
        assertEquals("steady_pass_alloc_bytes", rec["metric"]!!.jsonPrimitive.content)
        assertEquals("bytes", rec["unit"]!!.jsonPrimitive.content)
        assertEquals(4, rec["sampleCount"]!!.jsonPrimitive.int)
        assertEquals(0.0, rec["min"]!!.jsonPrimitive.double, 1e-6)
        assertEquals(64.0, rec["median"]!!.jsonPrimitive.double, 1e-6)
        assertEquals(128.0, rec["max"]!!.jsonPrimitive.double, 1e-6)
    }

    @Test
    fun allocationHelperFailsWithSampleDetailsWhenBudgetExceeded() {
        val readings = ArrayDeque<Long>(
            listOf(
                500L, // support probe
                500L, // priming read
                1_000L,
                1_000L, // pass 0 -> 0B
                1_000L,
                1_512L, // pass 1 -> 512B (exceeds 256B ceiling)
                1_512L,
                1_576L, // pass 2 -> 64B
            ),
        )
        var thrown: AssertionError? = null
        try {
            val _ = BenchmarkAllocationHelper.measureAndRecord(
                suite = "AllocBudgetFailureBenchmarkTest",
                metric = "over_budget_alloc_bytes",
                sampleCount = 3,
                maxAllowedBytes = 256L,
                source = { readings.removeFirst() },
            ) { }
        } catch (err: AssertionError) {
            thrown = err
        }

        assertTrue("Expected AssertionError when allocation exceeds budget", thrown != null)
        val message = thrown!!.message.orEmpty()
        assertTrue("Expected suite and metric in failure message: $message", message.contains("AllocBudgetFailureBenchmarkTest::over_budget_alloc_bytes"))
        assertTrue("Expected max bytes in failure message: $message", message.contains("max=512B"))
        assertTrue("Expected budget bytes in failure message: $message", message.contains("budget=256B"))
        assertTrue("Expected sample array in failure message: $message", message.contains("[0, 512, 64]"))

        // Report should still be written for diagnostic inspection even when ceiling fails.
        val reportFile = File(tempDir, "AllocBudgetFailureBenchmarkTest.json")
        assertTrue("Expected diagnostic JSON report file to exist", reportFile.isFile)
    }

    @Test
    fun allocationHelperDegradesGracefullyWhenThreadMxBeanUnsupported() {
        var executed = 0
        val measurement = BenchmarkAllocationHelper.measureAndRecord(
            suite = "UnsupportedJvmBenchmarkTest",
            metric = "unavailable_alloc_bytes",
            sampleCount = 5,
            warmupPasses = 2,
            maxAllowedBytes = 0L,
            source = { -1L },
        ) {
            executed++
        }

        assertEquals(null, measurement)
        assertEquals(0, executed)
        val reportFile = File(tempDir, "UnsupportedJvmBenchmarkTest.json")
        assertTrue("Expected no JSON report when allocation accounting is unsupported", !reportFile.exists())
    }

    @Test
    fun recordAllocationsMeasuresLiveJvmZeroAllocPass() {
        val blackhole = BenchmarkBlackhole()
        var acc = 0L
        BenchmarkReporter.recordAllocations(
            suite = "LiveJvmAllocBenchmarkTest",
            metric = "zero_alloc_arithmetic_bytes",
            sampleCount = 30,
            warmupPasses = 10,
            maxAllowedBytes = 0L,
        ) { pass ->
            acc += (pass * 31 + 7).toLong()
            blackhole.consume(acc)
        }
        val _ = blackhole.flush()

        if (BenchmarkAllocationHelper.isSupported()) {
            val reportFile = File(tempDir, "LiveJvmAllocBenchmarkTest.json")
            assertTrue("Expected live JVM allocation report to be written", reportFile.isFile)
            val root = Json.parseToJsonElement(reportFile.readText(Charsets.UTF_8)).jsonObject
            val rec = root["cases"]!!.jsonArray[0].jsonObject
            assertEquals("bytes", rec["unit"]!!.jsonPrimitive.content)
            assertEquals(30, rec["sampleCount"]!!.jsonPrimitive.int)
            assertEquals(0.0, rec["max"]!!.jsonPrimitive.double, 1e-6)
        }
    }
}
