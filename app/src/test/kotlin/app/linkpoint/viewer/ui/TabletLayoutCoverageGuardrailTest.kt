package app.linkpoint.viewer.ui

import app.linkpoint.viewer.TabletLayoutCoverageScanner
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fast JVM static CI guardrail enforcing tablet layout matrix coverage, registry route coverage,
 * and `ResponsiveScreenContainer` usage on tablet routes.
 */
class TabletLayoutCoverageGuardrailTest {

    @Test
    fun repositoryMeetsAllTabletLayoutCoverageAndContainerGuardrails() {
        val report = TabletLayoutCoverageScanner.scanRepository()
        assertTrue(report.formatFailures(), report.isClean)
    }

    @Test
    fun catalogScreenRegistryAllEntriesIncludesGroupDetailViewAndWrappedAreaSearchPanel() {
        val allIds = CatalogScreenRegistry.ALL_ENTRIES.map { it.id }.toSet()
        assertTrue(
            "Expected CatalogScreenRegistry.ALL_ENTRIES to include 'group_detail'",
            "group_detail" in allIds,
        )
        assertTrue(
            "Expected CatalogScreenRegistry.ALL_ENTRIES to include 'area_search_wrapped'",
            "area_search_wrapped" in allIds,
        )
        val groupDetailEntry = requireNotNull(CatalogScreenRegistry.ALL_BY_ID["group_detail"])
        assertTrue(
            "Expected group_detail entry to target GroupDetailView",
            groupDetailEntry.composableName == "GroupDetailView",
        )
        val areaSearchEntry = requireNotNull(CatalogScreenRegistry.ALL_BY_ID["area_search_wrapped"])
        assertTrue(
            "Expected area_search_wrapped entry to target AreaSearchPanel",
            areaSearchEntry.composableName == "AreaSearchPanel",
        )
    }

    @Test
    fun matrixScannerFailsWhenSinglePaneOrPressTabletConfigsAreRemoved() {
        val splitOnlySource =
            """
            FormFactorMatrixConfig(
                name = "tablet_1024dp",
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
            )
            """.trimIndent()

        val violations = TabletLayoutCoverageScanner.scanMatrixTestSource(splitOnlySource)
        assertFalse("Expected split-only matrix source to fail guardrail", violations.isEmpty())
        assertTrue(
            "Expected single-pane 1024x768dp violation, got: $violations",
            violations.any { it.contains("1024x768dp") },
        )
        assertTrue(
            "Expected LayoutPacks.PRESS violation, got: $violations",
            violations.any { it.contains("LayoutPacks.PRESS") },
        )
        assertTrue(
            "Expected fontScale=1.5f violation, got: $violations",
            violations.any { it.contains("fontScale=1.5f") },
        )
    }

    @Test
    fun registryScannerFailsWhenGroupDetailOrWrappedAreaSearchIsRemoved() {
        val incompleteRegistry =
            """
            object CatalogScreenRegistry {
                val ALL_ENTRIES = ENTRIES + EXTENDED_ENTRIES
            }
            """.trimIndent()

        val violations = TabletLayoutCoverageScanner.scanCatalogScreenRegistrySource(incompleteRegistry)
        assertFalse("Expected incomplete registry to fail guardrail", violations.isEmpty())
        assertTrue(
            "Expected GroupDetailView violation, got: $violations",
            violations.any { it.contains("GroupDetailView") },
        )
        assertTrue(
            "Expected AreaSearchPanel violation, got: $violations",
            violations.any { it.contains("AreaSearchPanel") },
        )
    }

    @Test
    fun routeContainerScannerFailsWhenResponsiveScreenContainerWrapperIsRemoved() {
        val unwrappedRoot =
            """
            NavDestination.OBJECTS -> {
                AreaSearchPanel(host = host)
            }
            """.trimIndent()
        val unwrappedMore =
            """
            MoreScreen.AREA_SEARCH -> {
                AreaSearchPanel(host = host)
            }
            """.trimIndent()

        val violations = TabletLayoutCoverageScanner.scanTabletRouteContainers(
            rootSource = unwrappedRoot,
            moreScreensSource = unwrappedMore,
        )
        assertTrue(
            "Expected both Root.kt and MoreScreens.kt violations, got: $violations",
            violations.size == 2,
        )
    }

    @Test
    fun matrixScannerFailsWhenFlatTabletAll21PacksPortraitOrImeInsetsAreMissing() {
        val minimalSource =
            """
            FormFactorMatrixConfig(
                name = "tablet_1024dp_single_pane_press",
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                fontScale = 1.5f,
                useSplitHost = false,
                useShellChrome = true,
                layoutPack = LayoutPacks.PRESS,
            )
            """.trimIndent()

        val violations = TabletLayoutCoverageScanner.scanMatrixTestSource(minimalSource)
        assertTrue(
            "Expected flat tablet 21-pack landscape violation, got: $violations",
            violations.any { it.contains("1024x768dp") && it.contains("21-pack") },
        )
        assertTrue(
            "Expected flat tablet 21-pack portrait violation, got: $violations",
            violations.any { it.contains("800x1280dp") && it.contains("21-pack") },
        )
        assertTrue(
            "Expected portrait tablet 1.5x fontScale violation, got: $violations",
            violations.any { it.contains("portrait tablet") && it.contains("1.5f") },
        )
        assertTrue(
            "Expected portrait tablet RTL violation, got: $violations",
            violations.any { it.contains("portrait tablet") && it.contains("RTL") },
        )
        assertTrue(
            "Expected flat landscape tablet IME-open violation, got: $violations",
            violations.any { it.contains("1024x768dp") && it.contains("imeBottomDp") },
        )
        assertTrue(
            "Expected flat portrait tablet IME-open violation, got: $violations",
            violations.any { it.contains("portrait") && it.contains("imeBottomDp") },
        )
    }

    @Test
    fun insetScannerFailsWhenSystemBarOrCutoutFieldsOrDispatchAreMissing() {
        val imeOnlySource =
            """
            data class OverlayMatrixConfig(
                val name: String,
                val imeBottomDp: Float = 0f,
            )
            val insets = WindowInsets.ime
            WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
            """.trimIndent()

        val violations = TabletLayoutCoverageScanner.scanInsetConfigAndDispatch(
            fileLabel = "OverlayRegistry.kt",
            configClassName = "OverlayMatrixConfig",
            source = imeOnlySource,
        )
        assertTrue(
            "Expected statusBarTopDp field violation, got: $violations",
            violations.any { it.contains("statusBarTopDp") },
        )
        assertTrue(
            "Expected navigationBarBottomDp field violation, got: $violations",
            violations.any { it.contains("navigationBarBottomDp") },
        )
        assertTrue(
            "Expected displayCutoutTopDp field violation, got: $violations",
            violations.any { it.contains("displayCutoutTopDp") },
        )
        assertTrue(
            "Expected WindowInsets.statusBars observation violation, got: $violations",
            violations.any { it.contains("WindowInsets.statusBars") },
        )
        assertTrue(
            "Expected WindowInsetsCompat.Builder dispatch violation, got: $violations",
            violations.any { it.contains("WindowInsetsCompat.Builder()") },
        )
    }

    @Test
    fun railContractScannerFailsWhen12dpThresholdOrAll21FontScaleCoverageRegresses() {
        val weakenedRailSource =
            """
            WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.NONE)
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.NONE)
            val h = 640.dp
            val d = listOf(NavDestination.CHAT, NavDestination.RADAR, NavDestination.PARCEL)
            val slack = 12f * density
            for (chrome in NavChrome.entries) {
                val fontScale = 1.3f
            }
            """.trimIndent()

        val violations = TabletLayoutCoverageScanner.scanRailContractTestSource(weakenedRailSource)
        assertTrue(
            "Expected 12dp silent overflow threshold violation, got: $violations",
            violations.any { it.contains("12dp silent overflow") },
        )
        assertTrue(
            "Expected all-21 fontScale = 1.5f violation, got: $violations",
            violations.any { it.contains("1.5f") },
        )
        assertTrue(
            "Expected all-21 fontScale = 2.0f violation, got: $violations",
            violations.any { it.contains("2.0f") },
        )
    }

    @Test
    fun visualSnapshotScannerFailsWhenPortraitOrMultiScreenPackCoverageIsMissing() {
        val landscapeOnlyCatalog =
            """
            FormFactorMatrixConfig(
                name = "tablet_1024dp",
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
            )
            """.trimIndent()
        val settingsOnlyPack =
            """
            const val CANONICAL_SCREEN_ID = "settings"
            """.trimIndent()

        val violations = TabletLayoutCoverageScanner.scanVisualSnapshotSources(
            catalogSnapshotSource = landscapeOnlyCatalog,
            layoutPackSnapshotSource = settingsOnlyPack,
        )
        assertTrue(
            "Expected 768x1024dp portrait snapshot violation, got: $violations",
            violations.any { it.contains("768x1024dp") },
        )
        assertTrue(
            "Expected 800x1280dp portrait snapshot violation, got: $violations",
            violations.any { it.contains("800x1280dp") },
        )
        assertTrue(
            "Expected 840x1200dp portrait snapshot violation, got: $violations",
            violations.any { it.contains("840x1200dp") },
        )
        assertTrue(
            "Expected portrait RTL snapshot violation, got: $violations",
            violations.any { it.contains("RTL") },
        )
        assertTrue(
            "Expected multi-screen layout pack snapshot violation, got: $violations",
            violations.any { it.contains("chat") && it.contains("inventory") },
        )
    }

    @Test
    fun layoutInvariantCheckerScannerFailsWhenBroadOverlayOptOutOrImeSplitSupportRegresses() {
        val weakenedChecker =
            """
            private val OVERLAY_OPT_OUT_SUBSTRINGS = listOf("overlay", "tooltip")
            private fun verifyWideSplitInvariants(nodes: List<Node>) {}
            private fun verifyPortraitStackedSplitInvariants(nodes: List<Node>) {}
            """.trimIndent()

        val violations = TabletLayoutCoverageScanner.scanLayoutInvariantCheckerSource(weakenedChecker)
        assertTrue(
            "Expected broad overlay opt-out violation, got: $violations",
            violations.any { it.contains("\"overlay\"") },
        )
        assertTrue(
            "Expected verifyWideSplitInvariants imeBottomDp violation, got: $violations",
            violations.any { it.contains("verifyWideSplitInvariants") && it.contains("imeBottomDp") },
        )
        assertTrue(
            "Expected verifyPortraitStackedSplitInvariants imeBottomDp violation, got: $violations",
            violations.any { it.contains("verifyPortraitStackedSplitInvariants") && it.contains("imeBottomDp") },
        )
    }

    @Test
    fun matrixScannerFailsWhenFoldableBookOrTabletopConfigsAreMissing() {
        val flatOnlySource =
            """
            FormFactorMatrixConfig(
                name = "tablet_1024dp",
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                useSplitHost = false,
            )
            """.trimIndent()

        val violations = TabletLayoutCoverageScanner.scanMatrixTestSource(flatOnlySource)
        assertTrue(
            "Expected foldable BOOK 600x900dp violation, got: $violations",
            violations.any { it.contains("foldable BOOK") && it.contains("600x900dp") },
        )
        assertTrue(
            "Expected foldable BOOK 840x1200dp violation, got: $violations",
            violations.any { it.contains("foldable BOOK") && it.contains("840x1200dp") },
        )
        assertTrue(
            "Expected foldable TABLETOP 600x800dp violation, got: $violations",
            violations.any { it.contains("foldable TABLETOP") && it.contains("600x800dp") },
        )
        assertTrue(
            "Expected foldable TABLETOP 840x1200dp violation, got: $violations",
            violations.any { it.contains("foldable TABLETOP") && it.contains("840x1200dp") },
        )
        assertTrue(
            "Expected foldable BOOK IME-open violation, got: $violations",
            violations.any { it.contains("foldable BOOK") && it.contains("IME-open") },
        )
        assertTrue(
            "Expected foldable TABLETOP IME-open violation, got: $violations",
            violations.any { it.contains("foldable TABLETOP") && it.contains("IME-open") },
        )
        assertTrue(
            "Expected foldable all-21-pack sweep violation, got: $violations",
            violations.any { it.contains("runAll21NavChromePacksOnFoldablePosture") },
        )
    }
}
