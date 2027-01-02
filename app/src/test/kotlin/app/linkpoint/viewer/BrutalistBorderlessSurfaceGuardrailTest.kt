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

    @Test
    fun scannerCoversSiblingSurfaceWrappersAndReportsWrapperNames() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun BadSiblingWrappers() {
                ThemedViewportOverlay(
                    useDefaultBorder = false,
                ) {}
                ThemedClickableSurface(
                    onClick = {},
                    useDefaultBorder = false,
                ) {}
                ThemedToggleableSurface(
                    checked = false,
                    onCheckedChange = {},
                    useDefaultBorder = false,
                ) {}
            }
            @Composable
            fun GoodSiblingWrappers(customBorder: BorderStroke) {
                ThemedViewportOverlay(
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = true,
                ) {}
                ThemedClickableSurface(
                    onClick = {},
                    border = customBorder,
                    useDefaultBorder = false,
                ) {}
                ThemedToggleableSurface(
                    checked = true,
                    onCheckedChange = {},
                    borderColor = MaterialTheme.colorScheme.outline,
                    useDefaultBorder = false,
                ) {}
            }
            """.trimIndent()

        val violations = BrutalistBorderlessSurfaceScanner.scanSource("SiblingWrappers.kt", sample)
        assertEquals(
            "Expected 3 violations across sibling surface wrappers, got:\n${violations.joinToString("\n")}",
            3,
            violations.size,
        )
        assertEquals(
            listOf("ThemedViewportOverlay", "ThemedClickableSurface", "ThemedToggleableSurface"),
            violations.map { it.wrapperName },
        )
        assertEquals(listOf(4, 7, 11), violations.map { it.lineNumber })
        assertTrue(violations[0].toString().contains("ThemedViewportOverlay("))
        assertTrue(violations[1].toString().contains("ThemedClickableSurface("))
        assertTrue(violations[2].toString().contains("ThemedToggleableSurface("))
    }

    @Test
    fun scannerRejectsNullableBorderExpressionsAndAllowsNonNullConditionals() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun NullableBorderExpressions(
                flag: Boolean,
                border: BorderStroke,
                maybeBorder: BorderStroke?,
                color: Color,
            ) {
                ThemedSurface(
                    border = if (flag) null else border,
                    useDefaultBorder = false,
                ) {}
                ThemedViewportOverlay(
                    border = if (flag) border else null,
                    useDefaultBorder = false,
                ) {}
                ThemedClickableSurface(
                    onClick = {},
                    border = color.takeIf { it != Color.Unspecified }?.let { BorderStroke(1.dp, it) },
                    useDefaultBorder = false,
                ) {}
                ThemedToggleableSurface(
                    checked = flag,
                    onCheckedChange = {},
                    borderColor = maybeBorder?.let { color },
                    useDefaultBorder = false,
                ) {}
                ThemedSurface(
                    border = if (maybeBorder != null) border else BorderStroke(1.dp, color),
                    useDefaultBorder = false,
                ) {}
                ThemedSurface(
                    border = if (flag) null else border,
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = flag,
                ) {}
            }
            """.trimIndent()

        val violations = BrutalistBorderlessSurfaceScanner.scanSource("NullableBorders.kt", sample)
        assertEquals(
            "Expected 4 violations for nullable border/borderColor expressions, got:\n${violations.joinToString("\n")}",
            4,
            violations.size,
        )
        assertEquals(
            listOf(
                "ThemedSurface",
                "ThemedViewportOverlay",
                "ThemedClickableSurface",
                "ThemedToggleableSurface",
            ),
            violations.map { it.wrapperName },
        )
        assertEquals(listOf(9, 13, 17, 22), violations.map { it.lineNumber })
    }

    @Test
    fun scannerFlagsDoubleBorderFlushLeadingAndTrailingDividersAcrossAllWrappers() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun BadDoubleBorderBars(isOverlay: Boolean) {
                ThemedSurface(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ThemedHorizontalDivider()
                        Text("Docked bottom status bar")
                    }
                }
                ThemedViewportOverlay(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Column(Modifier.fillMaxWidth()) {
                        if (!isOverlay) {
                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        }
                        Text("Conditional leading divider")
                    }
                }
                ThemedClickableSurface(
                    onClick = {},
                    useDefaultBorder = true,
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text("Docked top search bar")
                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    }
                }
                ThemedToggleableSurface(
                    checked = true,
                    onCheckedChange = {},
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                        Text("Horizontal-only padding still leaves bottom flush")
                        if (isOverlay) {
                            ThemedHorizontalDivider()
                        }
                    }
                }
            }
            """.trimIndent()

        val violations = BrutalistBorderlessSurfaceScanner.scanSource("DoubleBorderBars.kt", sample)
        assertEquals(
            "Expected 4 double-border violations across all 4 surface wrappers, got:\n${violations.joinToString("\n")}",
            4,
            violations.size,
        )
        assertEquals(
            listOf(
                "ThemedSurface",
                "ThemedViewportOverlay",
                "ThemedClickableSurface",
                "ThemedToggleableSurface",
            ),
            violations.map { it.wrapperName },
        )
        assertEquals(
            List(4) { BrutalistBorderlessSurfaceScanner.ViolationKind.DOUBLE_BORDER_DOCKED_SURFACE },
            violations.map { it.kind },
        )
        assertEquals(listOf(4, 13, 24, 33), violations.map { it.lineNumber })
        assertTrue(violations[0].toString().contains("flush leading/trailing ThemedHorizontalDivider"))
    }

    @Test
    fun scannerAllowsInteriorDividersPaddedColumnsOptedOutDockedBarsAndMaskedSources() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun ThemedSurface(content: @Composable () -> Unit) {
                Column {
                    ThemedHorizontalDivider()
                    content()
                }
            }
            @Composable
            fun CleanSurfaces(items: List<String>, isViewportOverlay: Boolean) {
                // Interior divider between content rows in a bordered card
                ThemedSurface(containerColor = MaterialTheme.colorScheme.surface) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text("Row 1")
                        ThemedHorizontalDivider()
                        Text("Row 2")
                    }
                }
                // Loop-interior dividers in a bordered list card
                ThemedSurface(containerColor = MaterialTheme.colorScheme.surface) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        items.forEachIndexed { index, item ->
                            if (index > 0) {
                                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                            }
                            Text(item)
                        }
                    }
                }
                // Intervening vertical padding on Column
                ThemedSurface(containerColor = MaterialTheme.colorScheme.surface) {
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        ThemedHorizontalDivider()
                        Text("Padded column")
                        ThemedHorizontalDivider()
                    }
                }
                // Intervening contentPadding on ThemedSurface
                ThemedSurface(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentPadding = PaddingValues(12.dp),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ThemedHorizontalDivider()
                        Text("Padded surface")
                    }
                }
                // Explicit Brutalist opt-out on docked bar
                ThemedSurface(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = true,
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ThemedHorizontalDivider()
                        Text("Properly opted-out docked bar")
                    }
                }
                // Dynamic viewport-overlay vs docked bar opt-out
                ThemedSurface(
                    role = if (isViewportOverlay) ThemedSurfaceRole.VIEWPORT_OVERLAY else ThemedSurfaceRole.CARD,
                    useDefaultBorder = isViewportOverlay,
                    allowBorderlessInBrutalist = !isViewportOverlay,
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (!isViewportOverlay) {
                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        }
                        Text("Dynamic docked/floating strip")
                    }
                }
                /* ThemedSurface { Column { ThemedHorizontalDivider(); Text("Commented") } } */
                val doc = "ThemedSurface { Column { ThemedHorizontalDivider(); Text(\"String\") } }"
            }
            """.trimIndent()

        val violations = BrutalistBorderlessSurfaceScanner.scanSource("CleanSurfaces.kt", sample)
        assertTrue(
            "Expected zero violations for clean interior, padded, opted-out, and masked cases, got:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }
}
