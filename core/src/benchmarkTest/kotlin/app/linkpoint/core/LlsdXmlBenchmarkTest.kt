package app.linkpoint.core

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdDate
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Pure-JVM benchmark for [Llsd.parseXml] and [Llsd.toXml] across representative
 * Second Life XML capability and event-queue payloads.
 */
class LlsdXmlBenchmarkTest {

    private fun buildRepresentativePayload(): Map<String, Any?> {
        val entries = List(48) { idx ->
            mapOf(
                "item_id" to UUID(0x1000_0000L + idx, 0x2000_0000L + idx * 17L),
                "name" to "Second Life Inventory Item #$idx <mesh & pbr>",
                "enabled" to (idx % 2 == 0),
                "lod" to (idx % 4),
                "weight" to (0.125 * (idx + 1)),
                "created" to LlsdDate("2026-12-21T08:00:00Z"),
                "bounds" to listOf(-1.5 + idx * 0.01, -0.75, 0.0, 1.5, 0.75, 2.25),
                "blob" to ByteArray(32) { b -> ((idx * 31 + b * 7) and 0xFF).toByte() },
                "optional_note" to if (idx % 5 == 0) null else "slot-$idx",
            )
        }
        return mapOf(
            "region" to "Linkpoint XML Bench Sandbox",
            "agent_id" to UUID(0x2AAA_BBBB_CCCC_DDDDL, 0x1111_2222_3333_4444L),
            "version" to 2,
            "entries" to entries,
        )
    }

    @Test
    fun benchmarkLlsdXmlParseAndEncode() {
        val payload = buildRepresentativePayload()
        val xmlString = Llsd.toXml(payload)
        val xmlBytes = xmlString.toByteArray(Charsets.UTF_8)

        val parsed = Llsd.parseXml(xmlBytes).asLlsdMap()
        assertNotNull(parsed)
        assertEquals("Linkpoint XML Bench Sandbox", parsed?.get("region"))
        assertEquals(48, parsed?.get("entries").asLlsdList()?.size)

        val warmupBatches = 10
        val sampleCount = 30
        val opsPerSample = 20

        repeat(warmupBatches) {
            repeat(opsPerSample) {
                val map = Llsd.parseXml(xmlBytes).asLlsdMap()
                assertNotNull(map)
                val out = Llsd.toXml(payload)
                assertTrue(out.isNotEmpty())
            }
        }

        val parseSamplesNs = LongArray(sampleCount)
        val encodeSamplesNs = LongArray(sampleCount)
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        var checksum = 0L

        for (s in 0 until sampleCount) {
            val tParse0 = System.nanoTime()
            repeat(opsPerSample) {
                val map = Llsd.parseXml(xmlBytes).asLlsdMap()
                val size = map?.get("entries").asLlsdList()?.size ?: 0
                blackhole.consume(size)
                checksum += size
            }
            parseSamplesNs[s] = System.nanoTime() - tParse0

            val tEnc0 = System.nanoTime()
            repeat(opsPerSample) {
                val length = Llsd.toXml(payload).length
                blackhole.consume(length)
                checksum += length
            }
            encodeSamplesNs[s] = System.nanoTime() - tEnc0
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected positive checksum", checksum > 0L)
        assertTrue("Expected benchmark blackhole to consume results", blackhole.consumedCount > 0L)
        assertTrue("Expected benchmark blackhole state to advance", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = "LlsdXmlBenchmarkTest",
            metric = "parse_xml_complex_map_20ops",
            samplesNanos = parseSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "LlsdXmlBenchmarkTest",
            metric = "encode_xml_complex_map_20ops",
            samplesNanos = encodeSamplesNs,
            unit = "ms",
        )
    }
}
