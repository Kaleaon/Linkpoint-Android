package app.linkpoint.viewer

import app.linkpoint.core.BrutalistBorderlessSurfaceScanner
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.UiSourceRootManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

/**
 * CI static guardrail ensuring `ThemedSurface(..., useDefaultBorder = false)` calls across
 * all manifest UI modules explicitly declare `allowBorderlessInBrutalist` or supply a verified
 * non-null `border`, preventing unintended four-sided 1dp box borders and double hairlines in
 * Brutalist mode.
 */
class BrutalistBorderlessSurfaceGuardrailTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun noUnoptedBorderlessThemedSurfaceCallsAcrossManifestUiModules() {
        val expectedRoots = UiSourceRootManifest.loadUiKotlinSourceRootRelPaths()
        val resolvedRoots = BrutalistBorderlessSurfaceScanner.resolveMainKotlinRoots()
        assertEquals(
            "Scanner should resolve every manifest UI module root",
            expectedRoots.size,
            resolvedRoots.size,
        )

        val violations = BrutalistBorderlessSurfaceScanner.scanManifestUiModules()

        assertTrue(
            "Unopted ThemedSurface(..., useDefaultBorder = false) calls found across manifest UI modules. " +
                "Pass allowBorderlessInBrutalist explicitly or supply a non-null border:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerResolvesMultiModuleRootsAndReportsRepoRelativePathsWithoutCollisions() {
        val tempRepo = createTempDirectory("brutalist-scanner-multimodule").toFile()
        try {
            val manifestFile = File(tempRepo, UiSourceRootManifest.MANIFEST_REL_PATH)
            manifestFile.parentFile.mkdirs()
            manifestFile.writeText(
                """
                {
                  "schema_version": 1,
                  "ui_kotlin_source_roots": [
                    "feature-alpha/src/main/kotlin/app/linkpoint/viewer/ui",
                    "feature-beta/src/main/kotlin/app/linkpoint/viewer/ui"
                  ]
                }
                """.trimIndent(),
            )

            val alphaUiDir = File(tempRepo, "feature-alpha/src/main/kotlin/app/linkpoint/viewer/ui").apply { mkdirs() }
            val betaUiDir = File(tempRepo, "feature-beta/src/main/kotlin/app/linkpoint/viewer/ui").apply { mkdirs() }

            val unguardedSurface =
                """
                package app.linkpoint.viewer.ui
                @Composable
                fun SharedPanel() {
                    ThemedSurface(
                        useDefaultBorder = false,
                    ) {}
                }
                """.trimIndent()

            File(alphaUiDir, "SharedPanel.kt").writeText(unguardedSurface)
            File(betaUiDir, "SharedPanel.kt").writeText(unguardedSurface)

            val resolvedRoots = BrutalistBorderlessSurfaceScanner.resolveMainKotlinRoots(tempRepo)
            assertEquals(2, resolvedRoots.size)
            assertEquals(
                listOf(
                    File(tempRepo, "feature-alpha/src/main/kotlin").canonicalFile,
                    File(tempRepo, "feature-beta/src/main/kotlin").canonicalFile,
                ),
                resolvedRoots.map { it.canonicalFile },
            )

            val violations = BrutalistBorderlessSurfaceScanner.scanManifestUiModules(tempRepo)
            assertEquals(2, violations.size)
            assertEquals(
                listOf(
                    "feature-alpha/src/main/kotlin/app/linkpoint/viewer/ui/SharedPanel.kt",
                    "feature-beta/src/main/kotlin/app/linkpoint/viewer/ui/SharedPanel.kt",
                ),
                violations.map { it.filePath },
            )
            assertEquals(listOf(4, 4), violations.map { it.lineNumber })
        } finally {
            tempRepo.deleteRecursively()
        }
    }

    @Test
    fun scannerRejectsMissingAllowBorderlessAndAllowsOptedOutNonNullBordersCommentsAndStrings() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun BadOmittedBorderSurface() {
                ThemedSurface(
                    containerColor = Color.Transparent,
                    useDefaultBorder = false,
                ) {
                    Text("Missing Brutalist opt-out")
                }
            }
            @Composable
            fun BadExplicitNullBorderSurface() {
                ThemedSurface(
                    containerColor = Color.Transparent,
                    border = null,
                    useDefaultBorder = false,
                ) {
                    Text("Explicit null border without Brutalist opt-out")
                }
            }
            @Composable
            fun GoodOptedOutSurface(isIdleTransparent: Boolean) {
                ThemedSurface(
                    containerColor = Color.Transparent,
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = true,
                ) {
                    Text("Borderless in Brutalist")
                }
                ThemedSurface(
                    containerColor = Color.Transparent,
                    border = null,
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = isIdleTransparent,
                ) {
                    Text("Conditional Brutalist opt-out")
                }
                ThemedSurface(
                    containerColor = MaterialTheme.colorScheme.surface,
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = false,
                ) {
                    Text("Intentional Brutalist forced border")
                }
            }
            @Composable
            fun GoodExplicitBorderSurface(customBorder: BorderStroke) {
                ThemedSurface(
                    containerColor = MaterialTheme.colorScheme.surface,
                    border = customBorder,
                    useDefaultBorder = false,
                ) {
                    Text("Verified non-null border")
                }
                ThemedSurface(
                    containerColor = MaterialTheme.colorScheme.surface,
                    borderColor = MaterialTheme.colorScheme.outline,
                    useDefaultBorder = false,
                ) {
                    Text("Verified non-null borderColor")
                }
                ThemedSurface(
                    containerColor = MaterialTheme.colorScheme.surface,
                ) {
                    Text("Default border kept enabled")
                }
            }
            @Composable
            fun CommentsAndStringsOnly() {
                // ThemedSurface(useDefaultBorder = false) {}
                /* ThemedSurface(border = null, useDefaultBorder = false) {} */
                val docs = "ThemedSurface(useDefaultBorder = false) {}"
            }
            """.trimIndent()

        val violations = BrutalistBorderlessSurfaceScanner.scanSource("SampleChrome.kt", sample)
        assertEquals(
            "Expected exactly 2 violations (omitted border and explicit null border), got:\n${violations.joinToString("\n")}",
            2,
            violations.size,
        )
        assertEquals(4, violations[0].lineNumber)
        assertEquals(13, violations[1].lineNumber)
    }
}
