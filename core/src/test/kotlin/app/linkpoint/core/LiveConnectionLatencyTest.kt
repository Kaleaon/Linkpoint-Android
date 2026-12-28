package app.linkpoint.core

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LiveConnectionLatencyTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun loginAndReloginPreserveActualSubMillisecondHandshakeDurations() {
        val outDir = tempFolder.newFolder("connection")
        val recorder = LiveLatencyRecorder(
            suite = "OpenSimLiveSessionTest",
            testName = "connectionPrecision",
            outputDir = outDir,
            budgets = LiveLatencyBudgets(enforcementMode = BudgetEnforcementMode.STRICT),
        )
        recorder.recordSessionConnection(100_250_000L, 125_000L)
        recorder.recordSessionConnection(140_500_000L, 750_000L, relogin = true)
        recorder.finishAndEnforce()

        val decoded = Json.decodeFromString<LiveLatencyReport>(
            outDir.resolve("OpenSimLiveSessionTest-connectionPrecision.json").readText(Charsets.UTF_8),
        )
        assertEquals(
            listOf("login", "region_handshake", "relogin", "relogin_region_handshake"),
            decoded.operations.map { it.name },
        )
        val byName = decoded.operations.associateBy { it.name }
        assertEquals(100.25, byName.getValue("login").elapsedMs, 1e-6)
        assertEquals(0.125, byName.getValue("region_handshake").elapsedMs, 1e-6)
        assertEquals(140.5, byName.getValue("relogin").elapsedMs, 1e-6)
        assertEquals(0.75, byName.getValue("relogin_region_handshake").elapsedMs, 1e-6)
        assertTrue(decoded.operations.all { it.withinBudget })
    }
}
