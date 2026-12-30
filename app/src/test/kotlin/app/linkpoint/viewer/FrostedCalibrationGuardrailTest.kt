package app.linkpoint.viewer

import app.linkpoint.core.FrostedCalibrationScanner
import org.junit.Assert.assertEquals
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
    fun noOuterColorSchemeForegroundCapturesInGuardedFrostedSurfaces() {
        val mainRoots = FrostedCalibrationScanner.resolveMainKotlinRoots()
        val guardedTargets = listOf(
            "app/linkpoint/viewer/ui/NotificationBellAndToastHost.kt" to "AlertToastHost",
            "app/linkpoint/viewer/ui/RegionRestartEvacuationUi.kt" to "RegionRestartCountdownBanner",
            "app/linkpoint/viewer/ui/PrivacyShieldBanner.kt" to "PrivacyShieldScreenshotBanner",
            "app/linkpoint/viewer/ui/AppearanceLivePreviewCard.kt" to "LiveDesignPreviewCard",
            "app/linkpoint/viewer/ui/MoreScreens.kt" to "MoreProfileCard",
        )
        val violations = FrostedCalibrationScanner.scanGuardedOuterColorSchemeCaptures(
            mainRoots = mainRoots,
            guardedTargets = guardedTargets,
        )

        assertTrue(
            "Outer MaterialTheme.colorScheme foreground captures found inside guarded ThemedSurface content lambdas:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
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
            "Expected 17 outer ColorScheme violations (excluding nested sheetCs read and string title), got:\n${violations.joinToString("\n")}",
            17,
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
}
