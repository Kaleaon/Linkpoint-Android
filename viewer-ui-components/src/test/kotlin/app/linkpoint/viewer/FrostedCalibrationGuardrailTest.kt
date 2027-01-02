package app.linkpoint.viewer

import app.linkpoint.core.FrostedCalibrationScanner
import app.linkpoint.core.UiSourceRootManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CI static guardrail preventing `:app` production code from bypassing `FrostedSurfaceContentTheme`
 * contrast calibration on Liquid Glass surfaces, either by calling `Modifier.themedLiquidGlass(`
 * without `ThemedFrostedGlassHost`/`FrostedBackdropScope` or by reading outer
 * `MaterialTheme.colorScheme` foreground tokens inside a `ThemedSurface` content lambda.
 */
class FrostedCalibrationGuardrailTest {

    @Test
    fun noUncalibratedLiquidGlassCallsInAppMain() {
        val mainRoots = FrostedCalibrationScanner.resolveMainKotlinRoots()
        val violations = FrostedCalibrationScanner.scanUncalibratedLiquidGlassDirectories(mainRoots)

        assertTrue(
            "Uncalibrated themedLiquidGlass( calls found in manifest src/main/kotlin/ roots. " +
                "Use ThemedFrostedGlassHost or pair with FrostedBackdropScope:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun noOuterColorSchemeForegroundCapturesAcrossAllUiRoots() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val mainRoots = FrostedCalibrationScanner.resolveMainKotlinRoots(repoRoot)
        val existingPaths = UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, mainRoots)
            .map { it.first }
            .toSet()
        val manifest = FrostedCalibrationScanner.loadRatchetManifest(repoRoot)
        val violations = FrostedCalibrationScanner.scanOuterColorSchemeCapturesRepoRelative(
            repoRoot = repoRoot,
            mainRoots = mainRoots,
            includeOnContainerTokens = true,
        )
        val evaluation = FrostedCalibrationScanner.evaluateRatchet(
            label = "outer_color_scheme_capture_caps",
            violations = violations,
            recordedCaps = manifest.outerColorSchemeCaptureCaps,
            existingRepoRelativePaths = existingPaths,
        )

        assertTrue(evaluation.formatFailures(), evaluation.isClean)
    }

    @Test
    fun noAliasedOuterColorCapturesAcrossAllUiRoots() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val mainRoots = FrostedCalibrationScanner.resolveMainKotlinRoots(repoRoot)
        val existingPaths = UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, mainRoots)
            .map { it.first }
            .toSet()
        val manifest = FrostedCalibrationScanner.loadRatchetManifest(repoRoot)
        val violations = FrostedCalibrationScanner.scanAliasedOuterColorCapturesRepoRelative(
            repoRoot = repoRoot,
            mainRoots = mainRoots,
        )
        val evaluation = FrostedCalibrationScanner.evaluateRatchet(
            label = "aliased_outer_color_capture_caps",
            violations = violations,
            recordedCaps = manifest.aliasedOuterColorCaptureCaps,
            existingRepoRelativePaths = existingPaths,
        )

        assertTrue(evaluation.formatFailures(), evaluation.isClean)
    }

    @Test
    fun scannerRejectsUncalibratedLiquidGlassAndAllowsUnifiedHostScopeAndAllowlist() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun BadFrostedCard() {
                Box(modifier = Modifier.themedLiquidGlass(alpha = 0.80f)) {
                    Text("Uncalibrated")
                }
            }
            @Composable
            fun GoodUnifiedHostCard() {
                ThemedFrostedGlassHost(active = true) {
                    Text("Calibrated via unified host")
                }
            }
            @Composable
            fun GoodScopedCard() {
                Box(modifier = Modifier.themedLiquidGlass(alpha = 0.80f)) {
                    FrostedBackdropScope(active = true) {
                        Text("Calibrated via scope")
                    }
                }
            }
            fun Modifier.helperModifier(): Modifier = themedLiquidGlass(alpha = 0.80f)
            @Composable
            fun CommentsAndStringsOnly() {
                // Modifier.themedLiquidGlass(alpha = 0.80f)
                val docs = "Modifier.themedLiquidGlass(alpha = 0.80f)"
            }
            """.trimIndent()

        val violations = FrostedCalibrationScanner.scanUncalibratedLiquidGlassSource("SampleFrosted.kt", sample)
        assertEquals(1, violations.size)
        assertEquals(4, violations[0].lineNumber)
        assertEquals(FrostedCalibrationScanner.ViolationKind.UNCALIBRATED_LIQUID_GLASS, violations[0].kind)

        for (allowed in FrostedCalibrationScanner.LIQUID_GLASS_ALLOWLIST) {
            assertTrue(
                "Allowlisted primitive $allowed must not be flagged",
                FrostedCalibrationScanner.scanUncalibratedLiquidGlassSource("ui/components/$allowed", sample).isEmpty(),
            )
        }
    }

    @Test
    fun scannerRejectsOuterColorSchemeForegroundCapturesAndAllowsParameterArgsAndRebinds() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun BadBanner() {
                val cs = MaterialTheme.colorScheme
                ThemedSurface(
                    containerColor = cs.surfaceContainerHigh,
                    border = BorderStroke(1.dp, cs.error),
                ) {
                    Icon(tint = cs.error)
                    Text(text = "Title", color = cs.onSurface)
                    Text(text = "Body", color = cs.onSurfaceVariant)
                }
            }
            @Composable
            fun GoodBanner() {
                val cs = MaterialTheme.colorScheme
                ThemedSurface(
                    containerColor = cs.surfaceContainerHigh,
                    border = BorderStroke(1.dp, cs.primary),
                ) {
                    val surfaceCs = MaterialTheme.colorScheme
                    Icon(tint = surfaceCs.primary)
                    Text(text = "Title", color = surfaceCs.onSurface)
                    Text(text = "Body", color = surfaceCs.onSurfaceVariant)
                }
            }
            @Composable
            fun GoodShadowedRebindBanner() {
                val cs = MaterialTheme.colorScheme
                ThemedSurface(containerColor = cs.surfaceContainerHigh) {
                    val cs = MaterialTheme.colorScheme
                    Text(text = "Rebound", color = cs.onSurface)
                }
            }
            """.trimIndent()

        val violations = FrostedCalibrationScanner.scanThemedSurfaceOuterColorSchemeCaptures("SampleBanner.kt", sample)
        assertEquals(3, violations.size)
        assertEquals(listOf(9, 10, 11), violations.map { it.lineNumber })
        assertTrue(violations.all { it.kind == FrostedCalibrationScanner.ViolationKind.OUTER_COLOR_SCHEME_CAPTURE })
    }

    @Test
    fun scannerCoversAllTenFrostedHostsNamedSlotsLocalSchemeAndNestedHosts() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun AllHostsAndSlots() {
                val cs = MaterialTheme.colorScheme
                val localCs = LocalLinkpointColorScheme.current
                ThemedCard(containerColor = cs.surfaceContainerHigh) {
                    Text("Card", color = cs.onSurface)
                }
                ThemedCard {
                    Text("BareCard", color = localCs.primary)
                }
                ThemedClickableSurface(onClick = {}) {
                    Text("Clickable", color = cs.secondary)
                }
                ThemedDialog(
                    title = "Literal String Title",
                    onDismissRequest = {},
                    headerActions = { Icon(tint = cs.primary) },
                    footer = { Text("Footer", color = cs.error) },
                ) {
                    Text("DialogBody", color = cs.tertiary)
                }
                ThemedAlertDialog(
                    onDismissRequest = {},
                    icon = { Icon(tint = cs.primary) },
                    title = { Text("AlertTitle", color = cs.onSurface) },
                    text = { Text("AlertText", color = cs.onSurfaceVariant) },
                    confirmButton = { Text("Confirm", color = localCs.primary) },
                    dismissButton = { Text("Dismiss", color = localCs.onSurfaceVariant) },
                )
                ThemedBottomSheet(
                    onDismissRequest = {},
                    header = { Text("Header", color = cs.onSurface) },
                    actions = { Text("Action", color = cs.primary) },
                ) {
                    val sheetCs = MaterialTheme.colorScheme
                    ThemedCard {
                        Text("NestedLegal", color = sheetCs.onSurface)
                    }
                    ThemedSurface {
                        Text("NestedStaleOuter", color = cs.error)
                    }
                }
                ThemedDropdownMenu(expanded = true, onDismissRequest = {}) {
                    Text("Menu", color = cs.onSurface)
                }
                ThemedExposedDropdownMenu(expanded = true, onDismissRequest = {}) {
                    Text("Exposed", color = localCs.primary)
                }
                FrostedBackdropScope(active = true) {
                    Text("Scope", color = cs.secondary)
                }
                ThemedFrostedGlassHost(active = true) {
                    Text("Host", color = cs.tertiary)
                }
            }
            """.trimIndent()

        val violations = FrostedCalibrationScanner.scanOuterColorSchemeCapturesSource("AllHostsAndSlots.kt", sample)
        assertEquals(
            "Expected 18 outer ColorScheme violations (excluding nested sheetCs read and string title), got:\n${violations.joinToString("\n")}",
            18,
            violations.size,
        )
        assertTrue(violations.none { it.line.contains("NestedLegal") })
        assertTrue(violations.any { it.line.contains("NestedStaleOuter") })
        assertTrue(violations.any { it.line.contains("BareCard") })
        assertTrue(violations.any { it.detail.contains("'footer' slot lambda") })
        assertTrue(violations.any { it.detail.contains("'headerActions' slot lambda") })
        assertTrue(violations.any { it.detail.contains("'confirmButton' slot lambda") })
        assertTrue(violations.any { it.detail.contains("'dismissButton' slot lambda") })
    }

    @Test
    fun scannerDetectsOuterOnContainerForegroundTokens() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun BadContainerTokens() {
                val cs = MaterialTheme.colorScheme
                ThemedSurface(
                    containerColor = cs.errorContainer,
                    contentColor = cs.onErrorContainer,
                ) {
                    Icon(tint = cs.onPrimaryContainer)
                    Text("Secondary", color = cs.onSecondaryContainer)
                    Text("Tertiary", color = cs.onTertiaryContainer)
                    Text("Error", color = cs.onErrorContainer)
                }
            }
            @Composable
            fun GoodContainerTokens() {
                val cs = MaterialTheme.colorScheme
                ThemedSurface(
                    containerColor = cs.errorContainer,
                    contentColor = cs.onErrorContainer,
                ) {
                    val surfaceCs = MaterialTheme.colorScheme
                    Icon(tint = LocalContentColor.current)
                    Text("Secondary", color = surfaceCs.onSecondaryContainer)
                }
            }
            """.trimIndent()

        val violations = FrostedCalibrationScanner.scanOuterColorSchemeCapturesSource("ContainerTokens.kt", sample)
        assertEquals(4, violations.size)
        assertEquals(listOf(9, 10, 11, 12), violations.map { it.lineNumber })
        assertTrue(violations.all { it.kind == FrostedCalibrationScanner.ViolationKind.OUTER_COLOR_SCHEME_CAPTURE })
    }

    @Test
    fun scannerDetectsAliasedOuterColorLocalsAndAllowsHostParamsNamedArgsAndRebinds() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun BadAliasedBanner(isCritical: Boolean, isWarning: Boolean) {
                val cs = MaterialTheme.colorScheme
                val containerColor = if (isCritical) cs.errorContainer else cs.secondaryContainer
                val contentColor = when {
                    isCritical -> cs.onErrorContainer
                    isWarning -> cs.onTertiaryContainer
                    else -> cs.onSecondaryContainer
                }
                var borderColor = when {
                    isCritical -> cs.error
                    isWarning -> cs.tertiary
                    else -> cs.secondary
                }
                val directAccent = MaterialTheme.colorScheme.primary
                ThemedSurface(
                    containerColor = containerColor,
                    contentColor = contentColor,
                    borderColor = borderColor,
                ) {
                    Icon(tint = contentColor)
                    Text(text = "Title", color = contentColor)
                    ThemedHudChip(accent = borderColor)
                    Text(text = "Direct", color = directAccent)
                }
            }
            @Composable
            fun GoodAliasedBanner(isCritical: Boolean) {
                val cs = MaterialTheme.colorScheme
                val contentColor = if (isCritical) cs.onErrorContainer else cs.onSecondaryContainer
                val borderColor = if (isCritical) cs.error else cs.secondary
                ThemedSurface(
                    containerColor = cs.errorContainer,
                    contentColor = contentColor,
                    borderColor = borderColor,
                ) {
                    val contentColor = LocalContentColor.current
                    val surfaceCs = MaterialTheme.colorScheme
                    ThemedSurface(contentColor = contentColor) {
                        Icon(tint = contentColor)
                        Text(text = "Safe", color = surfaceCs.onSurface)
                    }
                }
            }
            """.trimIndent()

        val violations = FrostedCalibrationScanner.scanAliasedOuterColorCapturesSource("AliasedBanner.kt", sample)
        assertEquals(
            "Expected 4 aliased outer Color local violations, got:\n${violations.joinToString("\n")}",
            4,
            violations.size,
        )
        assertEquals(listOf(22, 23, 24, 25), violations.map { it.lineNumber })
        assertTrue(violations.all { it.kind == FrostedCalibrationScanner.ViolationKind.ALIASED_OUTER_COLOR_CAPTURE })
    }

    @Test
    fun scannerCoversThemedDockedSheetSurfaceAndThemedViewportOverlay() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun DockedAndViewportHosts(isDragging: Boolean) {
                val cs = MaterialTheme.colorScheme
                val accent = cs.primary
                ThemedDockedSheetSurface(
                    accentColor = accent,
                    dragHandle = { handleStyle, defaultHandleColor ->
                        ThemedSheetDragHandle(
                            style = handleStyle,
                            color = if (isDragging) accent else defaultHandleColor,
                            secondaryColor = cs.secondary,
                        )
                    },
                ) {
                    Text("DockedBody", color = cs.onSurfaceVariant)
                    Icon(tint = accent)
                }
                ThemedViewportOverlay(containerColor = cs.surfaceContainerHigh) {
                    Text("OverlayTitle", color = cs.onPrimaryContainer)
                    Icon(tint = accent)
                }
                ThemedViewportOverlay {
                    val overlayCs = MaterialTheme.colorScheme
                    Text("CalibratedOverlay", color = overlayCs.onSurface)
                }
            }
            """.trimIndent()

        val directViolations = FrostedCalibrationScanner.scanOuterColorSchemeCapturesSource(
            filePath = "DockedAndViewportHosts.kt",
            source = sample,
            includeOnContainerTokens = true,
        )
        assertEquals(
            "Expected 2 direct outer ColorScheme violations (excluding dragHandle and calibrated overlay), got:\n${directViolations.joinToString("\n")}",
            2,
            directViolations.size,
        )
        assertTrue(directViolations.any { it.detail.contains("ThemedDockedSheetSurface content lambda") && it.line.contains("DockedBody") })
        assertTrue(directViolations.any { it.detail.contains("ThemedViewportOverlay content lambda") && it.line.contains("OverlayTitle") })
        assertTrue(directViolations.none { it.line.contains("ThemedSheetDragHandle") || it.line.contains("secondaryColor") })

        val aliasedViolations = FrostedCalibrationScanner.scanAliasedOuterColorCapturesSource(
            filePath = "DockedAndViewportHosts.kt",
            source = sample,
        )
        assertEquals(
            "Expected 2 aliased outer Color violations (excluding dragHandle), got:\n${aliasedViolations.joinToString("\n")}",
            2,
            aliasedViolations.size,
        )
        assertTrue(aliasedViolations.any { it.detail.contains("ThemedDockedSheetSurface content lambda") })
        assertTrue(aliasedViolations.any { it.detail.contains("ThemedViewportOverlay content lambda") })
        assertTrue(aliasedViolations.none { it.line.contains("isDragging") })
    }

    @Test
    fun scannerExcludesNonColorLocalsFromAliasedCaptureTracking() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun NonColorLocalsAndRealColorAlias(active: Boolean) {
                val cs = MaterialTheme.colorScheme
                val cardModifier = when {
                    active -> Modifier.fillMaxWidth().background(cs.primary)
                    else -> Modifier.fillMaxWidth()
                }
                val parsed = remember(cs.primary) {
                    val keywordStyle = SpanStyle(color = cs.primary)
                    buildAnnotatedString { append("hello") }
                }
                val border = look.borderStroke(color = cs.error)
                val labelStyle = remember(cs.onSurfaceVariant) {
                    baseLabelStyle.copy(color = cs.onSurfaceVariant)
                }
                val lslTransformation = remember(cs.primary) {
                    LslSyntaxTransformation.fromTheme(cs.primary)
                }
                val rowSurfaceStyle = resolveQueuedChatRowSurfaceStyle(accent = cs.primary)
                val explicitNonColor: CustomPaletteHolder = CustomPaletteHolder(cs.primary)
                val realColorAlias: Color = if (active) cs.primary else cs.onSurfaceVariant
                ThemedSurface(modifier = cardModifier) {
                    Text(text = parsed.text, style = labelStyle, modifier = cardModifier)
                    ThemedCard(border = border) {
                        Text(text = "Nested", color = realColorAlias)
                    }
                    useExtras(lslTransformation, rowSurfaceStyle, explicitNonColor)
                }
            }
            """.trimIndent()

        val violations = FrostedCalibrationScanner.scanAliasedOuterColorCapturesSource(
            filePath = "NonColorLocals.kt",
            source = sample,
        )
        assertEquals(
            "Expected only realColorAlias to be flagged, got:\n${violations.joinToString("\n")}",
            1,
            violations.size,
        )
        assertTrue(violations[0].detail.contains("'realColorAlias'"))
    }

    @Test
    fun ratchetEvaluatorRejectsUnlistedExceededStaleAndInvalidCaps() {
        fun sampleViolation(path: String, line: Int) = FrostedCalibrationScanner.Violation(
            kind = FrostedCalibrationScanner.ViolationKind.OUTER_COLOR_SCHEME_CAPTURE,
            filePath = path,
            lineNumber = line,
            line = "Text(color = cs.onPrimaryContainer)",
            detail = "synthetic violation",
        )

        val existing = setOf("a/FileA.kt", "b/FileB.kt", "c/FileC.kt", "d/FileD.kt")

        val exactMatch = FrostedCalibrationScanner.evaluateRatchet(
            label = "test_caps",
            violations = listOf(sampleViolation("a/FileA.kt", 10), sampleViolation("a/FileA.kt", 12)),
            recordedCaps = mapOf("a/FileA.kt" to 2),
            existingRepoRelativePaths = existing,
        )
        assertTrue(exactMatch.formatFailures(), exactMatch.isClean)

        val unlisted = FrostedCalibrationScanner.evaluateRatchet(
            label = "test_caps",
            violations = listOf(sampleViolation("b/FileB.kt", 20)),
            recordedCaps = emptyMap(),
            existingRepoRelativePaths = existing,
        )
        assertFalse(unlisted.isClean)
        assertTrue(unlisted.formatFailures().contains("Unlisted files with violations"))
        assertTrue(unlisted.formatFailures().contains("b/FileB.kt"))

        val exceeded = FrostedCalibrationScanner.evaluateRatchet(
            label = "test_caps",
            violations = listOf(sampleViolation("a/FileA.kt", 10), sampleViolation("a/FileA.kt", 12)),
            recordedCaps = mapOf("a/FileA.kt" to 1),
            existingRepoRelativePaths = existing,
        )
        assertFalse(exceeded.isClean)
        assertTrue(exceeded.formatFailures().contains("cap=1, actual=2"))

        val stale = FrostedCalibrationScanner.evaluateRatchet(
            label = "test_caps",
            violations = listOf(sampleViolation("a/FileA.kt", 10)),
            recordedCaps = mapOf("a/FileA.kt" to 2, "c/FileC.kt" to 1),
            existingRepoRelativePaths = existing,
        )
        assertFalse(stale.isClean)
        assertTrue(stale.formatFailures().contains("Stale ratchet baseline entries"))
        assertTrue(stale.formatFailures().contains("lower cap to 1"))
        assertTrue(stale.formatFailures().contains("remove entry"))

        val invalid = FrostedCalibrationScanner.evaluateRatchet(
            label = "test_caps",
            violations = emptyList(),
            recordedCaps = mapOf("d/FileD.kt" to 0, "missing/Deleted.kt" to 1),
            existingRepoRelativePaths = existing,
        )
        assertFalse(invalid.isClean)
        assertTrue(invalid.formatFailures().contains("non-positive cap=0"))
        assertTrue(invalid.formatFailures().contains("was not found in scanned UI roots"))
    }

    @Test
    fun remediatedSharedControlsAndGuardedSheetsHaveZeroRatchetEntries() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val manifest = FrostedCalibrationScanner.loadRatchetManifest(repoRoot)
        val zeroBaselineFiles = listOf(
            "app/src/main/kotlin/app/linkpoint/viewer/ui/SystemDialogSheetHost.kt",
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/VehicleCockpitOverlay.kt",
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/WorldTargetPickerSheet.kt",
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/components/BedtimeWindDownSheet.kt",
            "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/AccessibleTagChipControls.kt",
            "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/AccessibleToggleAndMenuControls.kt",
            "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/ConfirmDestructiveDialog.kt",
            "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/DesktopMenuBarControls.kt",
            "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/DesktopTaskbarControls.kt",
            "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/LinkpointAsyncStateView.kt",
        )
        for (path in zeroBaselineFiles) {
            assertFalse(
                "$path must not have an outer_color_scheme_capture_caps ratchet entry",
                path in manifest.outerColorSchemeCaptureCaps,
            )
            assertFalse(
                "$path must not have an aliased_outer_color_capture_caps ratchet entry",
                path in manifest.aliasedOuterColorCaptureCaps,
            )
        }
        assertTrue(
            "viewer-ui-components must have zero outer_color_scheme_capture_caps ratchet entries",
            manifest.outerColorSchemeCaptureCaps.keys.none { it.startsWith("viewer-ui-components/") },
        )
        assertTrue(
            "viewer-ui-components must have zero aliased_outer_color_capture_caps ratchet entries",
            manifest.aliasedOuterColorCaptureCaps.keys.none { it.startsWith("viewer-ui-components/") },
        )
    }
}
