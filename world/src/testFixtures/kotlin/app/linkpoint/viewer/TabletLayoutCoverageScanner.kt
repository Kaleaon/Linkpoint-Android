package app.linkpoint.viewer

import java.io.File

/**
 * Static CI guardrail scanner enforcing tablet layout test matrix coverage, registry route
 * coverage, and `ResponsiveScreenContainer` usage on tablet routes.
 *
 * Placed in `world/src/testFixtures` alongside other viewer test fixtures so unit tests remain
 * fast, self-contained, and compliant with `tools/ci/check_source_scraping_tests.py` without
 * coupling UI-only changes to `:core` or OpenSim live gates.
 */
object TabletLayoutCoverageScanner {

    data class ConfigCall(
        val name: String,
        val viewportWidthDp: Float?,
        val viewportHeightDp: Float?,
        val fontScale: Float,
        val useSplitHost: Boolean,
        val layoutPack: String?,
    )

    data class ScanReport(
        val violations: List<String>,
    ) {
        val isClean: Boolean
            get() = violations.isEmpty()

        fun formatFailures(): String = buildString {
            appendLine("Tablet layout coverage guardrail violations (${violations.size}):")
            for (violation in violations) {
                appendLine("  - $violation")
            }
        }
    }

    private val FORM_FACTOR_CONFIG_BLOCK_RE = Regex(
        """FormFactorMatrixConfig\s*\(([\s\S]*?)\)""",
    )
    private val NAME_ARG_RE = Regex("""\bname\s*=\s*"([^"]+)"""")
    private val WIDTH_ARG_RE = Regex("""\bviewportWidthDp\s*=\s*([0-9]+(?:\.[0-9]+)?)f?\b""")
    private val HEIGHT_ARG_RE = Regex("""\bviewportHeightDp\s*=\s*([0-9]+(?:\.[0-9]+)?)f?\b""")
    private val FONT_SCALE_ARG_RE = Regex("""\bfontScale\s*=\s*([0-9]+(?:\.[0-9]+)?)f?\b""")
    private val SPLIT_HOST_ARG_RE = Regex("""\buseSplitHost\s*=\s*(true|false)\b""")
    private val LAYOUT_PACK_ARG_RE = Regex("""\blayoutPack\s*=\s*([A-Za-z0-9_.]+)""")

    fun resolveRepoRoot(): File {
        val candidates = listOf(
            File("."),
            File(".."),
        )
        for (candidate in candidates) {
            val canonical = candidate.canonicalFile
            if (File(canonical, "app/src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").isFile) {
                return canonical
            }
        }
        error("Could not locate Linkpoint-Android repository root from ${File(".").canonicalPath}")
    }

    fun parseFormFactorMatrixConfigs(source: String): List<ConfigCall> = FORM_FACTOR_CONFIG_BLOCK_RE
        .findAll(source)
        .map { match ->
            val body = match.groupValues[1]
            ConfigCall(
                name = NAME_ARG_RE.find(body)?.groupValues?.get(1).orEmpty(),
                viewportWidthDp = WIDTH_ARG_RE.find(body)?.groupValues?.get(1)?.toFloatOrNull(),
                viewportHeightDp = HEIGHT_ARG_RE.find(body)?.groupValues?.get(1)?.toFloatOrNull(),
                fontScale = FONT_SCALE_ARG_RE.find(body)?.groupValues?.get(1)?.toFloatOrNull() ?: 1.0f,
                useSplitHost = SPLIT_HOST_ARG_RE.find(body)?.groupValues?.get(1)?.toBooleanStrictOrNull() ?: false,
                layoutPack = LAYOUT_PACK_ARG_RE.find(body)?.groupValues?.get(1),
            )
        }
        .toList()

    fun scanMatrixTestSource(source: String): List<String> {
        val violations = mutableListOf<String>()
        val configs = parseFormFactorMatrixConfigs(source)

        val requiredSinglePaneViewports = listOf(
            1024f to 768f,
            800f to 1280f,
            840f to 1200f,
            1280f to 800f,
        )
        for ((width, height) in requiredSinglePaneViewports) {
            val covered = configs.any { cfg ->
                !cfg.useSplitHost &&
                    cfg.viewportWidthDp == width &&
                    cfg.viewportHeightDp == height
            }
            if (!covered) {
                violations += "CatalogFormFactorMatrixComposeRobolectricTest.kt is missing a single-pane " +
                    "(useSplitHost = false) tablet matrix run at ${width.toInt()}x${height.toInt()}dp"
            }
        }

        val requiredSinglePaneFontScales = listOf(1.5f, 2.0f)
        for (scale in requiredSinglePaneFontScales) {
            val covered = configs.any { cfg ->
                !cfg.useSplitHost &&
                    (cfg.viewportWidthDp ?: 0f) >= 800f &&
                    cfg.fontScale == scale
            }
            if (!covered) {
                violations += "CatalogFormFactorMatrixComposeRobolectricTest.kt is missing a single-pane " +
                    "(useSplitHost = false) tablet matrix run at fontScale=${scale}f"
            }
        }

        val hasPressSplit = configs.any { cfg ->
            cfg.useSplitHost &&
                (cfg.viewportWidthDp ?: 0f) >= 800f &&
                cfg.layoutPack == "LayoutPacks.PRESS"
        }
        if (!hasPressSplit) {
            violations += "CatalogFormFactorMatrixComposeRobolectricTest.kt is missing a split-host " +
                "(useSplitHost = true) tablet matrix run with layoutPack = LayoutPacks.PRESS"
        }

        val hasPressSinglePane = configs.any { cfg ->
            !cfg.useSplitHost &&
                (cfg.viewportWidthDp ?: 0f) >= 800f &&
                cfg.layoutPack == "LayoutPacks.PRESS"
        }
        if (!hasPressSinglePane) {
            violations += "CatalogFormFactorMatrixComposeRobolectricTest.kt is missing a single-pane " +
                "(useSplitHost = false) tablet matrix run with layoutPack = LayoutPacks.PRESS"
        }

        return violations
    }

    fun scanCatalogScreenRegistrySource(source: String): List<String> {
        val violations = mutableListOf<String>()

        val hasGroupDetailEntry = Regex(
            """composableName\s*=\s*"GroupDetailView"[\s\S]{0,600}initialSelectedGroupId\s*=""",
        ).containsMatchIn(source)
        if (!hasGroupDetailEntry) {
            violations += "CatalogScreenRegistry.kt must register a selected-group GroupDetailView entry " +
                "(composableName = \"GroupDetailView\" with initialSelectedGroupId)"
        }

        val hasWrappedAreaSearchEntry = Regex(
            """composableName\s*=\s*"AreaSearchPanel"[\s\S]{0,900}ResponsiveScreenContainer[\s\S]{0,800}AreaSearchPanel\s*\(""",
        ).containsMatchIn(source)
        if (!hasWrappedAreaSearchEntry) {
            violations += "CatalogScreenRegistry.kt must register a ResponsiveScreenContainer-wrapped " +
                "AreaSearchPanel entry"
        }

        val includesRouteEntriesInAllEntries = Regex(
            """val\s+ALL_ENTRIES\s*:[^\n]*=[^\n]*TABLET_ROUTE_ENTRIES""",
        ).containsMatchIn(source)
        if (!includesRouteEntriesInAllEntries) {
            violations += "CatalogScreenRegistry.ALL_ENTRIES must include TABLET_ROUTE_ENTRIES so " +
                "GroupDetailView and wrapped AreaSearchPanel run inside matrix suites"
        }

        return violations
    }

    fun scanTabletRouteContainers(
        rootSource: String,
        moreScreensSource: String,
        areaSearchWorkspaceHostSource: String? = null,
    ): List<String> {
        val violations = mutableListOf<String>()

        val workspaceHostWrapsAreaSearch = areaSearchWorkspaceHostSource != null &&
            Regex(
                """fun\s+AreaSearchWorkspaceHost\s*\([\s\S]{0,700}ResponsiveScreenContainer[\s\S]{0,600}AreaSearchPanel\s*\(""",
            ).containsMatchIn(areaSearchWorkspaceHostSource)

        val rootObjectsInlineWrapped = Regex(
            """NavDestination\.OBJECTS\s*->[\s\S]{0,700}ResponsiveScreenContainer[\s\S]{0,500}AreaSearchPanel\s*\(""",
        ).containsMatchIn(rootSource)
        val rootObjectsDelegatesToHost = Regex(
            """NavDestination\.OBJECTS\s*->[\s\S]{0,300}AreaSearchWorkspaceHost\s*\(""",
        ).containsMatchIn(rootSource) && workspaceHostWrapsAreaSearch
        if (!rootObjectsInlineWrapped && !rootObjectsDelegatesToHost) {
            violations += "Root.kt NavDestination.OBJECTS route must wrap AreaSearchPanel inside ResponsiveScreenContainer"
        }

        val moreAreaSearchInlineWrapped = Regex(
            """MoreScreen\.AREA_SEARCH\s*->[\s\S]{0,700}ResponsiveScreenContainer[\s\S]{0,500}AreaSearchPanel\s*\(""",
        ).containsMatchIn(moreScreensSource)
        val moreAreaSearchDelegatesToHost = Regex(
            """MoreScreen\.AREA_SEARCH\s*->[\s\S]{0,300}AreaSearchWorkspaceHost\s*\(""",
        ).containsMatchIn(moreScreensSource) && workspaceHostWrapsAreaSearch
        if (!moreAreaSearchInlineWrapped && !moreAreaSearchDelegatesToHost) {
            violations += "MoreScreens.kt MoreScreen.AREA_SEARCH route must wrap AreaSearchPanel inside ResponsiveScreenContainer"
        }

        return violations
    }

    fun scanRailContractTestSource(source: String): List<String> {
        val violations = mutableListOf<String>()

        val hasStatusAndNavInsets = source.contains("WindowInsetsCompat.Type.statusBars()") &&
            source.contains("WindowInsetsCompat.Type.navigationBars()")
        if (!hasStatusAndNavInsets) {
            violations += "TabletRailNonOverflowContractRobolectricTest.kt must dispatch realistic " +
                "statusBars() and navigationBars() WindowInsetsCompat values"
        }

        val hasShortLandscape640 = Regex("""height\s*=\s*640\.dp""").containsMatchIn(source)
        if (!hasShortLandscape640) {
            violations += "TabletRailNonOverflowContractRobolectricTest.kt must test 1024x640dp short landscape viewports"
        }

        val hasNonWorldDestinations = source.contains("NavDestination.CHAT") &&
            source.contains("NavDestination.RADAR") &&
            source.contains("NavDestination.PARCEL")
        if (!hasNonWorldDestinations) {
            violations += "TabletRailNonOverflowContractRobolectricTest.kt must test non-World destinations " +
                "(CHAT, RADAR, PARCEL) that add inline rail sub-views"
        }

        return violations
    }

    fun scanRepository(repoRoot: File = resolveRepoRoot()): ScanReport {
        val matrixTestFile = File(
            repoRoot,
            "app/src/test/kotlin/app/linkpoint/viewer/ui/CatalogFormFactorMatrixComposeRobolectricTest.kt",
        )
        val registryFile = File(
            repoRoot,
            "app/src/test/kotlin/app/linkpoint/viewer/ui/CatalogScreenRegistry.kt",
        )
        val railTestFile = File(
            repoRoot,
            "app/src/test/kotlin/app/linkpoint/viewer/ui/TabletRailNonOverflowContractRobolectricTest.kt",
        )
        val rootFiles = listOf(
            File(repoRoot, "app/src/main/kotlin/app/linkpoint/viewer/ui/Root.kt"),
            File(repoRoot, "app/src/main/kotlin/app/linkpoint/viewer/ui/RootDestinationRouting.kt"),
        ).filter { it.isFile }
        val moreScreensFile = File(
            repoRoot,
            "app/src/main/kotlin/app/linkpoint/viewer/ui/MoreScreens.kt",
        )
        val areaSearchWorkspaceHostFile = File(
            repoRoot,
            "app/src/main/kotlin/app/linkpoint/viewer/ui/AreaSearchWorkspaceHost.kt",
        )

        val violations = mutableListOf<String>()
        violations += scanMatrixTestSource(matrixTestFile.readText(Charsets.UTF_8))
        violations += scanCatalogScreenRegistrySource(registryFile.readText(Charsets.UTF_8))
        violations += scanTabletRouteContainers(
            rootSource = rootFiles.joinToString("\n") { it.readText(Charsets.UTF_8) },
            moreScreensSource = moreScreensFile.readText(Charsets.UTF_8),
            areaSearchWorkspaceHostSource = areaSearchWorkspaceHostFile
                .takeIf { it.isFile }
                ?.readText(Charsets.UTF_8),
        )
        violations += scanRailContractTestSource(railTestFile.readText(Charsets.UTF_8))
        return ScanReport(violations)
    }
}
