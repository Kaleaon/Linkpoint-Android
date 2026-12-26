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
}
