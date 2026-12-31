package app.linkpoint.viewer.voice

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class WebRtcVoiceTransportStatsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `extractWebRtcTransportBytes prefers transport records when present`() {
        val records = listOf(
            "transport" to mapOf<String, Any?>(
                "bytesReceived" to 120_000L,
                "bytesSent" to 85_000L,
            ),
            "inbound-rtp" to mapOf<String, Any?>(
                "bytesReceived" to 90_000L,
            ),
            "outbound-rtp" to mapOf<String, Any?>(
                "bytesSent" to 60_000L,
            ),
        )
        val stats = extractWebRtcTransportBytes(records)
        assertEquals(120_000L, stats.bytesReceived)
        assertEquals(85_000L, stats.bytesSent)
        assertEquals(205_000L, stats.totalBytes)
    }

    @Test
    fun `extractWebRtcTransportBytes falls back to inbound and outbound RTP streams when transport records are absent`() {
        val records = listOf(
            "inbound-rtp" to mapOf<String, Any?>("bytesReceived" to "40000"),
            "inbound-rtp" to mapOf<String, Any?>("bytesReceived" to 15_000),
            "outbound-rtp" to mapOf<String, Any?>("bytesSent" to 25_000L),
            "candidate-pair" to mapOf<String, Any?>("bytesReceived" to 999_999L),
        )
        val stats = extractWebRtcTransportBytes(records)
        assertEquals(55_000L, stats.bytesReceived)
        assertEquals(25_000L, stats.bytesSent)
        assertEquals(80_000L, stats.totalBytes)
    }

    @Test
    fun `extractWebRtcTransportBytes clamps negative and malformed values to zero`() {
        val records = listOf(
            "transport" to mapOf<String, Any?>(
                "bytesReceived" to -500L,
                "bytesSent" to "not-a-number",
            ),
        )
        val stats = extractWebRtcTransportBytes(records)
        assertEquals(0L, stats.bytesReceived)
        assertEquals(0L, stats.bytesSent)
        assertEquals(0L, stats.totalBytes)
    }
}
