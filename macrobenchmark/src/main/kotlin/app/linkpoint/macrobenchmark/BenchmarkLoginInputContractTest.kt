package app.linkpoint.macrobenchmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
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
}
