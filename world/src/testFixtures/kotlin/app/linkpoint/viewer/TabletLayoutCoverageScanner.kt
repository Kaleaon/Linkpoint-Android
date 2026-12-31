package app.linkpoint.viewer

import java.io.File

/**
 * Static CI guardrail scanner enforcing tablet layout test matrix coverage, registry route
 * coverage, inset dispatch, rail contract breadth, visual snapshot portrait/multi-screen breadth,
 * invariant checker hygiene, and `ResponsiveScreenContainer` usage on tablet routes.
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
        val postureKind: String? = null,
        val layoutDirection: String? = null,
        val imeBottomDp: Float = 0f,
        val statusBarTopDp: Float = 0f,
        val navigationBarBottomDp: Float = 0f,
        val displayCutoutTopDp: Float = 0f,
    )

    data class FlatTabletPackSweepCall(
        val viewportWidthDp: Float?,
        val viewportHeightDp: Float?,
    )

    data class FoldablePackSweepCall(
        val viewportWidthDp: Float?,
        val viewportHeightDp: Float?,
        val postureKind: String?,
        val fontScale: Float = 1.0f,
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
    private val FLAT_TABLET_PACK_SWEEP_RE = Regex(
        """runAll21NavChromePacksOnFlatTablet\s*\(([\s\S]*?)\)""",
    )
    private val FOLDABLE_PACK_SWEEP_RE = Regex(
        """runAll21NavChromePacksOnFoldablePosture\s*\(([\s\S]*?)\)""",
    )
    private val NAME_ARG_RE = Regex("""\bname\s*=\s*"([^"]+)"""")
    private val WIDTH_ARG_RE = Regex("""\bviewportWidthDp\s*=\s*([0-9]+(?:\.[0-9]+)?)f?\b""")
    private val HEIGHT_ARG_RE = Regex("""\bviewportHeightDp\s*=\s*([0-9]+(?:\.[0-9]+)?)f?\b""")
    private val FONT_SCALE_ARG_RE = Regex("""\bfontScale\s*=\s*([0-9]+(?:\.[0-9]+)?)f?\b""")
    private val SPLIT_HOST_ARG_RE = Regex("""\buseSplitHost\s*=\s*(true|false)\b""")
    private val LAYOUT_PACK_ARG_RE = Regex("""\blayoutPack\s*=\s*([A-Za-z0-9_.]+)""")
    private val POSTURE_KIND_ARG_RE = Regex("""\bpostureKind\s*=\s*([A-Za-z0-9_.]+)""")
    private val LAYOUT_DIRECTION_ARG_RE = Regex("""\blayoutDirection\s*=\s*([A-Za-z0-9_.]+)""")
    private val IME_BOTTOM_ARG_RE = Regex("""\bimeBottomDp\s*=\s*([0-9]+(?:\.[0-9]+)?)f?\b""")
    private val STATUS_BAR_TOP_ARG_RE = Regex("""\bstatusBarTopDp\s*=\s*([0-9]+(?:\.[0-9]+)?)f?\b""")
    private val NAV_BAR_BOTTOM_ARG_RE = Regex("""\bnavigationBarBottomDp\s*=\s*([0-9]+(?:\.[0-9]+)?)f?\b""")
    private val DISPLAY_CUTOUT_TOP_ARG_RE = Regex("""\bdisplayCutoutTopDp\s*=\s*([0-9]+(?:\.[0-9]+)?)f?\b""")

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
                postureKind = POSTURE_KIND_ARG_RE.find(body)?.groupValues?.get(1),
                layoutDirection = LAYOUT_DIRECTION_ARG_RE.find(body)?.groupValues?.get(1),
                imeBottomDp = IME_BOTTOM_ARG_RE.find(body)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f,
                statusBarTopDp = STATUS_BAR_TOP_ARG_RE.find(body)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f,
                navigationBarBottomDp = NAV_BAR_BOTTOM_ARG_RE.find(body)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f,
                displayCutoutTopDp = DISPLAY_CUTOUT_TOP_ARG_RE.find(body)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f,
            )
        }
        .toList()

    fun parseFlatTabletPackSweeps(source: String): List<FlatTabletPackSweepCall> = FLAT_TABLET_PACK_SWEEP_RE
        .findAll(source)
        .map { match ->
            val body = match.groupValues[1]
            FlatTabletPackSweepCall(
                viewportWidthDp = WIDTH_ARG_RE.find(body)?.groupValues?.get(1)?.toFloatOrNull(),
                viewportHeightDp = HEIGHT_ARG_RE.find(body)?.groupValues?.get(1)?.toFloatOrNull(),
            )
        }
        .toList()

    fun parseFoldablePackSweeps(source: String): List<FoldablePackSweepCall> = FOLDABLE_PACK_SWEEP_RE
        .findAll(source)
        .map { match ->
            val body = match.groupValues[1]
            FoldablePackSweepCall(
                viewportWidthDp = WIDTH_ARG_RE.find(body)?.groupValues?.get(1)?.toFloatOrNull(),
                viewportHeightDp = HEIGHT_ARG_RE.find(body)?.groupValues?.get(1)?.toFloatOrNull(),
                postureKind = POSTURE_KIND_ARG_RE.find(body)?.groupValues?.get(1),
                fontScale = FONT_SCALE_ARG_RE.find(body)?.groupValues?.get(1)?.toFloatOrNull() ?: 1.0f,
            )
        }
        .toList()

    private fun ConfigCall.isFlatPosture(): Boolean = postureKind == null || postureKind == "DevicePostureKind.FLAT"

    private fun ConfigCall.isBookPosture(): Boolean = postureKind == "DevicePostureKind.BOOK"

    private fun ConfigCall.isTabletopPosture(): Boolean = postureKind == "DevicePostureKind.TABLETOP"

    private fun ConfigCall.isPortraitTablet(): Boolean = isFlatPosture() &&
        (viewportWidthDp ?: 0f) >= 768f &&
        (viewportHeightDp ?: 0f) > (viewportWidthDp ?: 0f)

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

        // All-21-pack flat tablet Robolectric sweeps (landscape + portrait).
        val flatTabletSweeps = parseFlatTabletPackSweeps(source)
        val requiredFlatTabletSweepViewports = listOf(
            1024f to 768f,
            800f to 1280f,
            840f to 1200f,
        )
        for ((width, height) in requiredFlatTabletSweepViewports) {
            val covered = flatTabletSweeps.any { sweep ->
                sweep.viewportWidthDp == width && sweep.viewportHeightDp == height
            }
            if (!covered) {
                violations += "CatalogFormFactorMatrixComposeRobolectricTest.kt is missing a flat tablet " +
                    "all-21-pack sweep (runAll21NavChromePacksOnFlatTablet) at ${width.toInt()}x${height.toInt()}dp"
            }
        }

        // Portrait tablet accessibility (1.5x, 2.0x) and RTL matrix configs.
        for (scale in listOf(1.5f, 2.0f)) {
            val covered = configs.any { cfg ->
                cfg.isPortraitTablet() && cfg.fontScale == scale
            }
            if (!covered) {
                violations += "CatalogFormFactorMatrixComposeRobolectricTest.kt is missing a portrait tablet " +
                    "matrix run at fontScale=${scale}f"
            }
        }
        val hasPortraitTabletRtl = configs.any { cfg ->
            cfg.isPortraitTablet() && cfg.layoutDirection == "LayoutDirection.Rtl"
        }
        if (!hasPortraitTabletRtl) {
            violations += "CatalogFormFactorMatrixComposeRobolectricTest.kt is missing a portrait tablet " +
                "RTL (layoutDirection = LayoutDirection.Rtl) matrix run"
        }

        // Flat tablet IME-open + system bar + cutout inset configs (landscape + portrait).
        val hasFlatLandscapeTabletIme = configs.any { cfg ->
            cfg.isFlatPosture() &&
                cfg.viewportWidthDp == 1024f &&
                cfg.viewportHeightDp == 768f &&
                cfg.imeBottomDp > 0f &&
                cfg.statusBarTopDp > 0f &&
                cfg.navigationBarBottomDp > 0f
        }
        if (!hasFlatLandscapeTabletIme) {
            violations += "CatalogFormFactorMatrixComposeRobolectricTest.kt is missing a flat landscape " +
                "tablet (1024x768dp) IME-open config with non-zero imeBottomDp, statusBarTopDp, and navigationBarBottomDp"
        }
        val hasFlatPortraitTabletIme = configs.any { cfg ->
            cfg.isPortraitTablet() &&
                (cfg.viewportWidthDp == 800f || cfg.viewportWidthDp == 840f) &&
                cfg.imeBottomDp > 0f &&
                cfg.statusBarTopDp > 0f &&
                cfg.navigationBarBottomDp > 0f
        }
        if (!hasFlatPortraitTabletIme) {
            violations += "CatalogFormFactorMatrixComposeRobolectricTest.kt is missing a flat portrait " +
                "tablet (800x1280dp or 840x1200dp) IME-open config with non-zero imeBottomDp, statusBarTopDp, and navigationBarBottomDp"
        }

        // Foldable BOOK and TABLETOP matrix configs (600dp + 840dp, default and IME-open).
        val requiredFoldableBookViewports = listOf(
            600f to 900f,
            840f to 1200f,
        )
        for ((width, height) in requiredFoldableBookViewports) {
            val covered = configs.any { cfg ->
                cfg.isBookPosture() &&
                    cfg.useSplitHost &&
                    cfg.viewportWidthDp == width &&
                    cfg.viewportHeightDp == height &&
                    cfg.imeBottomDp == 0f
            }
            if (!covered) {
                violations += "CatalogFormFactorMatrixComposeRobolectricTest.kt is missing a foldable BOOK " +
                    "(postureKind = DevicePostureKind.BOOK, useSplitHost = true) matrix run at ${width.toInt()}x${height.toInt()}dp"
            }
            val imeCovered = configs.any { cfg ->
                cfg.isBookPosture() &&
                    cfg.useSplitHost &&
                    cfg.viewportWidthDp == width &&
                    cfg.viewportHeightDp == height &&
                    cfg.imeBottomDp > 0f
            }
            if (!imeCovered) {
                violations += "CatalogFormFactorMatrixComposeRobolectricTest.kt is missing a foldable BOOK " +
                    "IME-open (imeBottomDp > 0f) matrix run at ${width.toInt()}x${height.toInt()}dp"
            }
        }

        val requiredFoldableTabletopViewports = listOf(
            600f to 800f,
            840f to 1200f,
        )
        for ((width, height) in requiredFoldableTabletopViewports) {
            val covered = configs.any { cfg ->
                cfg.isTabletopPosture() &&
                    cfg.useSplitHost &&
                    cfg.viewportWidthDp == width &&
                    cfg.viewportHeightDp == height &&
                    cfg.imeBottomDp == 0f
            }
            if (!covered) {
                violations += "CatalogFormFactorMatrixComposeRobolectricTest.kt is missing a foldable TABLETOP " +
                    "(postureKind = DevicePostureKind.TABLETOP, useSplitHost = true) matrix run at ${width.toInt()}x${height.toInt()}dp"
            }
            val imeCovered = configs.any { cfg ->
                cfg.isTabletopPosture() &&
                    cfg.useSplitHost &&
                    cfg.viewportWidthDp == width &&
                    cfg.viewportHeightDp == height &&
                    cfg.imeBottomDp > 0f
            }
            if (!imeCovered) {
                violations += "CatalogFormFactorMatrixComposeRobolectricTest.kt is missing a foldable TABLETOP " +
                    "IME-open (imeBottomDp > 0f) matrix run at ${width.toInt()}x${height.toInt()}dp"
            }
        }

        val hasFoldableBookFontScale15 = configs.any { cfg ->
            cfg.isBookPosture() && cfg.fontScale == 1.5f
        }
        if (!hasFoldableBookFontScale15) {
            violations += "CatalogFormFactorMatrixComposeRobolectricTest.kt is missing a foldable BOOK " +
                "matrix run at fontScale=1.5f"
        }
        val hasFoldableBookRtl = configs.any { cfg ->
            cfg.isBookPosture() && cfg.layoutDirection == "LayoutDirection.Rtl"
        }
        if (!hasFoldableBookRtl) {
            violations += "CatalogFormFactorMatrixComposeRobolectricTest.kt is missing a foldable BOOK " +
                "RTL (layoutDirection = LayoutDirection.Rtl) matrix run"
        }

        // All-21-pack foldable BOOK and TABLETOP sweeps (600dp + 840dp).
        val foldableSweeps = parseFoldablePackSweeps(source)
        val requiredFoldableSweeps = listOf(
            Triple(600f, 900f, "DevicePostureKind.BOOK"),
            Triple(600f, 800f, "DevicePostureKind.TABLETOP"),
            Triple(840f, 1200f, "DevicePostureKind.BOOK"),
            Triple(840f, 1200f, "DevicePostureKind.TABLETOP"),
        )
        for ((width, height, posture) in requiredFoldableSweeps) {
            val covered = foldableSweeps.any { sweep ->
                sweep.viewportWidthDp == width &&
                    sweep.viewportHeightDp == height &&
                    sweep.postureKind == posture
            }
            if (!covered) {
                violations += "CatalogFormFactorMatrixComposeRobolectricTest.kt is missing a foldable " +
                    "all-21-pack sweep (runAll21NavChromePacksOnFoldablePosture) for $posture at ${width.toInt()}x${height.toInt()}dp"
            }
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

        violations += scanInsetConfigAndDispatch(
            fileLabel = "CatalogScreenRegistry.kt",
            configClassName = "FormFactorMatrixConfig",
            source = source,
        )

        return violations
    }

    private fun extractBalancedParenBlock(source: String, openParenIndex: Int): String? {
        if (openParenIndex !in source.indices || source[openParenIndex] != '(') return null
        var depth = 0
        for (i in openParenIndex until source.length) {
            when (source[i]) {
                '(' -> depth++

                ')' -> {
                    depth--
                    if (depth == 0) return source.substring(openParenIndex + 1, i)
                }
            }
        }
        return null
    }

    fun scanInsetConfigAndDispatch(
        fileLabel: String,
        configClassName: String,
        source: String,
    ): List<String> {
        val violations = mutableListOf<String>()
        val configDeclMatch = Regex(
            """data\s+class\s+$configClassName\s*\(""",
        ).find(source)
        val configDeclBody = if (configDeclMatch != null) {
            extractBalancedParenBlock(source, configDeclMatch.range.last).orEmpty()
        } else {
            ""
        }
        val requiredFields = listOf(
            "imeBottomDp",
            "statusBarTopDp",
            "navigationBarBottomDp",
            "displayCutoutTopDp",
        )
        for (field in requiredFields) {
            if (!Regex("""\bval\s+$field\s*:\s*Float""").containsMatchIn(configDeclBody)) {
                violations += "$fileLabel $configClassName must declare Float inset field '$field'"
            }
        }

        val requiredObservedInsets = listOf(
            "WindowInsets.statusBars",
            "WindowInsets.navigationBars",
            "WindowInsets.displayCutout",
            "WindowInsets.ime",
        )
        for (observed in requiredObservedInsets) {
            if (!source.contains(observed)) {
                violations += "$fileLabel must observe $observed in Compose host before dispatching synthetic insets"
            }
        }

        val builderDispatchRe = Regex(
            """WindowInsetsCompat\.Builder\(\)[\s\S]{0,600}WindowInsetsCompat\.Type\.statusBars\(\)[\s\S]{0,600}WindowInsetsCompat\.Type\.navigationBars\(\)[\s\S]{0,600}WindowInsetsCompat\.Type\.displayCutout\(\)[\s\S]{0,600}WindowInsetsCompat\.Type\.ime\(\)""",
        )
        if (!builderDispatchRe.containsMatchIn(source)) {
            violations += "$fileLabel must dispatch statusBars(), navigationBars(), displayCutout(), and ime() " +
                "together via WindowInsetsCompat.Builder()"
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

        val hasStatusAndNavInsetsBuilder = Regex(
            """WindowInsetsCompat\.Builder\(\)[\s\S]{0,400}WindowInsetsCompat\.Type\.statusBars\(\)[\s\S]{0,400}WindowInsetsCompat\.Type\.navigationBars\(\)""",
        ).containsMatchIn(source)
        if (!hasStatusAndNavInsetsBuilder) {
            violations += "TabletRailNonOverflowContractRobolectricTest.kt must dispatch realistic " +
                "statusBars() and navigationBars() via WindowInsetsCompat.Builder()"
        }

        val hasShortLandscape640 = Regex("""height\s*=\s*640\.dp|640\.dp""").containsMatchIn(source)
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

        if (Regex("""12f\s*\*""").containsMatchIn(source)) {
            violations += "TabletRailNonOverflowContractRobolectricTest.kt must not use a 12dp silent overflow threshold"
        }

        for (scale in listOf("1.3f", "1.5f", "2.0f")) {
            val scaleAll21Re = Regex(
                """NavChrome\.entries[\s\S]{0,1200}fontScale\s*=\s*$scale""",
            )
            if (!scaleAll21Re.containsMatchIn(source)) {
                violations += "TabletRailNonOverflowContractRobolectricTest.kt must test all 21 NavChrome.entries " +
                    "at fontScale = $scale"
            }
        }

        return violations
    }

    fun scanVisualSnapshotSources(
        catalogSnapshotSource: String,
        layoutPackSnapshotSource: String,
    ): List<String> {
        val violations = mutableListOf<String>()
        val catalogConfigs = parseFormFactorMatrixConfigs(catalogSnapshotSource)

        val requiredPortraitBuckets = listOf(
            768f to 1024f,
            800f to 1280f,
            840f to 1200f,
        )
        for ((width, height) in requiredPortraitBuckets) {
            val covered = catalogConfigs.any { cfg ->
                cfg.isFlatPosture() &&
                    cfg.viewportWidthDp == width &&
                    cfg.viewportHeightDp == height
            }
            if (!covered) {
                violations += "CatalogFormFactorVisualSnapshotTest.kt is missing a portrait tablet snapshot " +
                    "bucket at ${width.toInt()}x${height.toInt()}dp"
            }
        }

        for (scale in listOf(1.5f, 2.0f)) {
            val covered = catalogConfigs.any { cfg ->
                cfg.isPortraitTablet() && cfg.fontScale == scale
            }
            if (!covered) {
                violations += "CatalogFormFactorVisualSnapshotTest.kt is missing a portrait tablet snapshot " +
                    "bucket at fontScale=${scale}f"
            }
        }
        val hasPortraitRtlSnapshot = catalogConfigs.any { cfg ->
            cfg.isPortraitTablet() && cfg.layoutDirection == "LayoutDirection.Rtl"
        }
        if (!hasPortraitRtlSnapshot) {
            violations += "CatalogFormFactorVisualSnapshotTest.kt is missing a portrait tablet RTL snapshot bucket"
        }

        val hasMultiScreenPackChat = Regex("""screenId\s*=\s*"chat"""").containsMatchIn(layoutPackSnapshotSource)
        val hasMultiScreenPackInventory = Regex("""screenId\s*=\s*"inventory"""").containsMatchIn(layoutPackSnapshotSource)
        if (!hasMultiScreenPackChat || !hasMultiScreenPackInventory) {
            violations += "LayoutPackMatrixVisualSnapshotTest.kt must cover representative multi-pane and " +
                "input-heavy screens (\"chat\" and \"inventory\") beyond CANONICAL_SCREEN_ID = \"settings\" on tablets"
        }

        return violations
    }

    fun scanLayoutInvariantCheckerSource(source: String): List<String> {
        val violations = mutableListOf<String>()
        val optOutBlock = Regex(
            """OVERLAY_OPT_OUT_SUBSTRINGS\s*=\s*listOf\s*\(([\s\S]*?)\)""",
        ).find(source)?.groupValues?.get(1).orEmpty()
        if (Regex(""""overlay"""").containsMatchIn(optOutBlock)) {
            violations += "LayoutInvariantChecker.kt OVERLAY_OPT_OUT_SUBSTRINGS must not contain the broad " +
                "\"overlay\" substring; use explicit scoped tags instead"
        }

        val wideSplitSig = Regex(
            """fun\s+verifyWideSplitInvariants\s*\(([\s\S]*?)\)""",
        ).find(source)?.groupValues?.get(1).orEmpty()
        if (!wideSplitSig.contains("imeBottomDp")) {
            violations += "LayoutInvariantChecker.kt verifyWideSplitInvariants must accept imeBottomDp"
        }

        val portraitSplitSig = Regex(
            """fun\s+verifyPortraitStackedSplitInvariants\s*\(([\s\S]*?)\)""",
        ).find(source)?.groupValues?.get(1).orEmpty()
        if (!portraitSplitSig.contains("imeBottomDp")) {
            violations += "LayoutInvariantChecker.kt verifyPortraitStackedSplitInvariants must accept imeBottomDp"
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
        val overlayRegistryFile = File(
            repoRoot,
            "app/src/test/kotlin/app/linkpoint/viewer/ui/OverlayRegistry.kt",
        )
        val railTestFile = File(
            repoRoot,
            "app/src/test/kotlin/app/linkpoint/viewer/ui/TabletRailNonOverflowContractRobolectricTest.kt",
        )
        val catalogSnapshotFile = File(
            repoRoot,
            "app/src/test/kotlin/app/linkpoint/viewer/ui/CatalogFormFactorVisualSnapshotTest.kt",
        )
        val layoutPackSnapshotFile = File(
            repoRoot,
            "app/src/test/kotlin/app/linkpoint/viewer/ui/LayoutPackMatrixVisualSnapshotTest.kt",
        )
        val layoutInvariantCheckerFile = File(
            repoRoot,
            "app/src/test/kotlin/app/linkpoint/viewer/ui/LayoutInvariantChecker.kt",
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
        violations += scanInsetConfigAndDispatch(
            fileLabel = "OverlayRegistry.kt",
            configClassName = "OverlayMatrixConfig",
            source = overlayRegistryFile.readText(Charsets.UTF_8),
        )
        violations += scanTabletRouteContainers(
            rootSource = rootFiles.joinToString("\n") { it.readText(Charsets.UTF_8) },
            moreScreensSource = moreScreensFile.readText(Charsets.UTF_8),
            areaSearchWorkspaceHostSource = areaSearchWorkspaceHostFile
                .takeIf { it.isFile }
                ?.readText(Charsets.UTF_8),
        )
        violations += scanRailContractTestSource(railTestFile.readText(Charsets.UTF_8))
        violations += scanVisualSnapshotSources(
            catalogSnapshotSource = catalogSnapshotFile.readText(Charsets.UTF_8),
            layoutPackSnapshotSource = layoutPackSnapshotFile.readText(Charsets.UTF_8),
        )
        violations += scanLayoutInvariantCheckerSource(layoutInvariantCheckerFile.readText(Charsets.UTF_8))
        return ScanReport(violations)
    }
}
