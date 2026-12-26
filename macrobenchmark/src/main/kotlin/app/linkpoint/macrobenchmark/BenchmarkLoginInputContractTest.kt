package app.linkpoint.macrobenchmark

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BenchmarkLoginInputContractTest {
    @Test
    fun nameRequiresExactAccessibilityEcho() {
        assertTrue(benchmarkLoginInputEchoMatches("Fixture Resident", "Fixture Resident", secureField = false))
        assertFalse(benchmarkLoginInputEchoMatches("Fixture Resident", "Fixture", secureField = false))
        assertFalse(benchmarkLoginInputEchoMatches("Fixture Resident", null, secureField = false))
    }

    @Test
    fun secureFieldRequiresOnlyTheExpectedMaskedLength() {
        assertTrue(benchmarkLoginInputEchoMatches("fixture", "•••••••", secureField = true))
        assertFalse(benchmarkLoginInputEchoMatches("fixture", "••••••", secureField = true))
        assertFalse(benchmarkLoginInputEchoMatches("fixture", "fixture", secureField = true))
        assertFalse(benchmarkLoginInputEchoMatches("fixture", null, secureField = true))
        assertFalse(benchmarkLoginInputEchoMatches("", null, secureField = true))
        assertFalse(benchmarkLoginInputEchoMatches("fixture", "••••••x", secureField = true))
    }

    @Test
    fun diagnosticsNeverEchoUntrustedStringsOrRawHierarchyContent() {
        val username = "sentinel-username"
        val password = "sentinel-password"
        val summary = safeBenchmarkUiDiagnosticSummary(
            currentPackage = username,
            presentResourceIds = listOf("login_name_input", "login_password_input", username, password, "<node text=\"$password\" />"),
            extraContext = "backend=$username/$password",
        )
        assertFalse(summary.contains(username))
        assertFalse(summary.contains(password))
        assertTrue(summary.contains("foreground=other"))
        assertTrue(summary.contains("category=viewport"))
        assertTrue(summary.contains("resIds=[login_name_input, login_password_input]"))
    }

    @Test
    fun verifyMeshHitsAllowsZeroHitsOnlyForZeroMeshWorkloads() {
        FrameTimingBenchmark.verifyMeshHits(
            meshCount = 0,
            meshHits = 0,
            context = "opengl_es/sparse-baseline",
            summary = "mesh=0",
        )
        val _ = assertThrows(AssertionError::class.java) {
            FrameTimingBenchmark.verifyMeshHits(
                meshCount = 0,
                meshHits = 1,
                context = "opengl_es/sparse-baseline",
                summary = "mesh=1",
            )
        }
    }

    @Test
    fun verifyMeshHitsRequiresPositiveHitsForMeshWorkloads() {
        FrameTimingBenchmark.verifyMeshHits(
            meshCount = 40,
            meshHits = 12,
            context = "filament-opengl_es/dense-pbr",
            summary = "mesh=12",
        )
        val _ = assertThrows(AssertionError::class.java) {
            FrameTimingBenchmark.verifyMeshHits(
                meshCount = 40,
                meshHits = 0,
                context = "filament-opengl_es/dense-pbr",
                summary = "mesh=0",
            )
        }
    }

    @Test
    fun buildBenchmarkTeleportCommandUsesOnlyShellSafePercentEncodedTokens() {
        val regions = listOf(
            "Bench teleport-churn 01",
            "Bench teleport-churn 02",
            "Bench + #1/Alpha",
            "O'Brien (North)*!",
            "Bench | & ; \u0024 = ? \u0060 \\ \"",
            "Région 雪 🏡 100%",
        )
        for (regionName in regions) {
            val command = BenchmarkConfig.buildBenchmarkTeleportCommand(regionName)
            assertFalse("Teleport command must not rely on shell quotes: $command", command.contains('"'))
            val tokens = command.split(Regex("\\s+"))
            val extraFlagIndex = tokens.indexOf("--es")
            assertTrue("Expected --es flag in command: $command", extraFlagIndex >= 0)
            assertEquals(BenchmarkConfig.EXTRA_BENCHMARK_TELEPORT_REGION_ENCODED, tokens[extraFlagIndex + 1])
            val encodedArg = tokens[extraFlagIndex + 2]
            assertEquals("Expected encoded region to be the final token", tokens.size - 1, extraFlagIndex + 2)
            assertTrue("Encoded region must be a shell-safe URI component", encodedArg.matches(Regex("(?:[a-zA-Z0-9._~-]|%[0-9A-F]{2})+")))
            assertEquals(regionName, Uri.decode(encodedArg))
        }
    }
}
