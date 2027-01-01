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
    fun noUnoptedBorderlessThemedSurfaceCallsInManifestUiModules() {
        val violations = BrutalistBorderlessSurfaceScanner.scanManifestUiModules()

        assertTrue(
            "Unopted ThemedSurface(..., useDefaultBorder = false) calls found across manifest UI modules. " +
                "Pass allowBorderlessInBrutalist explicitly or supply a non-null border:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun resolvesAllManifestMainRootsAndReportsRepoRelativePathsAcrossModules() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val expectedCount = UiSourceRootManifest.loadUiKotlinSourceRootRelPaths(repoRoot).size
        val resolvedRoots = BrutalistBorderlessSurfaceScanner.resolveMainKotlinRoots(repoRoot)
        val resolvedRelRoots = resolvedRoots.map {
            it.canonicalFile.relativeTo(repoRoot.canonicalFile).invariantSeparatorsPath
        }

        assertEquals(
            "Expected scanner to resolve every manifest UI module root",
            expectedCount,
            resolvedRoots.size,
        )
        listOf(
            "app/src/main/kotlin",
            "viewer-ui-components/src/main/kotlin",
            "viewer-host-ui/src/main/kotlin",
            "feature-build-studio/src/main/kotlin",
            "feature-settings/src/main/kotlin",
            "feature-inventory/src/main/kotlin",
            "feature-social/src/main/kotlin",
            "feature-world-tools/src/main/kotlin",
        ).forEach { expectedRoot ->
            assertTrue(
                "Expected $expectedRoot in resolved manifest roots: $resolvedRelRoots",
                expectedRoot in resolvedRelRoots,
            )
        }

        val tempRepo = createTempDirectory("brutalist-scanner-multi-module").toFile()
        try {
            val manifestFile = File(tempRepo, UiSourceRootManifest.MANIFEST_REL_PATH)
            check(requireNotNull(manifestFile.parentFile).mkdirs())
            manifestFile.writeText(
                """
                {
                  "schema_version": 1,
                  "ui_kotlin_source_roots": [
                    "module-a/src/main/kotlin/app/linkpoint/viewer/ui",
                    "module-b/src/main/kotlin/app/linkpoint/viewer/ui"
                  ]
                }
                """.trimIndent(),
            )
            val badSample =
                """
                package app.linkpoint.viewer.ui
                @Composable
                fun SampleBar() {
                    ThemedSurface(
                        useDefaultBorder = false,
                    ) {}
                }
                """.trimIndent()
            val fileA = File(tempRepo, "module-a/src/main/kotlin/app/linkpoint/viewer/ui/SampleBar.kt")
            val fileB = File(tempRepo, "module-b/src/main/kotlin/app/linkpoint/viewer/ui/SampleBar.kt")
            check(requireNotNull(fileA.parentFile).mkdirs())
            check(requireNotNull(fileB.parentFile).mkdirs())
            fileA.writeText(badSample)
            fileB.writeText(badSample)

            val violations = BrutalistBorderlessSurfaceScanner.scanManifestUiModules(tempRepo)
            assertEquals(
                listOf(
                    "module-a/src/main/kotlin/app/linkpoint/viewer/ui/SampleBar.kt",
                    "module-b/src/main/kotlin/app/linkpoint/viewer/ui/SampleBar.kt",
                ),
                violations.map { it.filePath },
            )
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
