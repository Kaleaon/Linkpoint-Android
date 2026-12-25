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
        assertFalse(benchmarkLoginInputEchoMatches("fixture", "••••••x", secureField = true))
    }
}
