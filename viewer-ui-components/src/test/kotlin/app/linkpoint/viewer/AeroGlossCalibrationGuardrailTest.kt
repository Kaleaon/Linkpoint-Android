package app.linkpoint.viewer

import app.linkpoint.core.AeroGlossCalibrationScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

/**
 * CI static guardrail preventing production UI code from painting `Modifier.frutigerAeroGloss(`
 * on a container host without pairing it with `GlossedBackdropScope(` (or an explicit primitive
 * allowlist entry).
 */
class AeroGlossCalibrationGuardrailTest {

    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    @Test
    fun noUncalibratedAeroGlossCallsInMainRoots() {
        val mainRoots = AeroGlossCalibrationScanner.resolveMainKotlinRoots()
        val violations = AeroGlossCalibrationScanner.scanUncalibratedAeroGlossDirectories(mainRoots)

        assertTrue(
            "Uncalibrated frutigerAeroGloss( calls found in manifest src/main/kotlin/ roots. " +
                "Pair with GlossedBackdropScope or add an explicit self-calibrating primitive allowlist entry:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsUncalibratedAeroGlossAndAllowsScopedHostModifierHelpersAndAllowlist() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun BadGlossCard() {
                Box(modifier = Modifier.frutigerAeroGloss(cornerRadius = 8.dp, tint = cs.surfaceContainerHigh)) {
                    Text("Uncalibrated")
                }
            }
            @Composable
            fun GoodScopedGlossCard() {
                Box(modifier = Modifier.frutigerAeroGloss(cornerRadius = 8.dp, tint = cs.surfaceContainerHigh)) {
                    GlossedBackdropScope(active = true) {
                        Text("Calibrated via scope")
                    }
                }
            }
            fun Modifier.helperGlossModifier(): Modifier = frutigerAeroGloss(cornerRadius = 8.dp)
            @Composable
            fun CommentsAndStringsOnly() {
                // Modifier.frutigerAeroGloss(cornerRadius = 8.dp)
                val docs = "Modifier.frutigerAeroGloss(cornerRadius = 8.dp)"
            }
            """.trimIndent()

        val violations = AeroGlossCalibrationScanner.scanUncalibratedAeroGlossSource("SampleGloss.kt", sample)
        assertEquals(1, violations.size)
        assertEquals(4, violations[0].lineNumber)
        assertEquals(AeroGlossCalibrationScanner.ViolationKind.UNCALIBRATED_AERO_GLOSS, violations[0].kind)

        for (allowed in AeroGlossCalibrationScanner.AERO_GLOSS_ALLOWLIST) {
            assertTrue(
                "Allowlisted primitive $allowed must not be flagged",
                AeroGlossCalibrationScanner.scanUncalibratedAeroGlossSource("ui/components/$allowed", sample).isEmpty(),
            )
        }
    }
}
