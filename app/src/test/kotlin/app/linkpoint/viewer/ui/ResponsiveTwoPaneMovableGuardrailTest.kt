package app.linkpoint.viewer.ui

import app.linkpoint.viewer.ResponsiveTwoPaneMovableScanner
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fast JVM static CI guardrail enforcing that responsive internal two-pane screens use
 * `MovableTwoPaneContainer`, `MovableListDetailContainer`, `MovableTwoPaneLayout`, or
 * `movableContentOf` so fold/unfold width transitions preserve scroll position, focus, and
 * local pane state.
 */
class ResponsiveTwoPaneMovableGuardrailTest {

    @Test
    fun repositoryMeetsAllResponsiveTwoPaneMovableGuardrails() {
        val report = ResponsiveTwoPaneMovableScanner.scanRepository()
        assertTrue(report.formatFailures(), report.isClean)
    }

    @Test
    fun scannerFlagsUnguardedTwoPaneRowColumnSplit() {
        val unguardedSource =
            """
            @Composable
            fun SampleResponsiveScreen() {
                BoxWithConstraints {
                    val isExpanded = windowLayoutClass.canUseInternalTwoPaneSplitInPane(maxWidth, splitSelection)
                    if (isExpanded) {
                        Row(Modifier.fillMaxSize()) {
                            primaryPane(Modifier.weight(1f))
                            secondaryPane(Modifier.weight(1f))
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            primaryPane(Modifier.fillMaxWidth())
                            secondaryPane(Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            """.trimIndent()

        val violations = ResponsiveTwoPaneMovableScanner.scanUiSource("SampleResponsiveScreen.kt", unguardedSource)
        assertFalse("Expected unguarded two-pane split to fail guardrail", violations.isEmpty())
    }

    @Test
    fun scannerFlagsUnguardedDirectIfTwoPaneSplit() {
        val unguardedDirect =
            """
            @Composable
            fun DirectSplitScreen() {
                BoxWithConstraints {
                    if (windowLayoutClass.canUseInternalTwoPaneSplitInPane(maxWidth, splitSelection)) {
                        Row(Modifier.fillMaxSize()) {
                            primaryPane(Modifier.weight(1f))
                            secondaryPane(Modifier.weight(1f))
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            primaryPane(Modifier.fillMaxWidth())
                            secondaryPane(Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            """.trimIndent()

        val violations = ResponsiveTwoPaneMovableScanner.scanUiSource("DirectSplitScreen.kt", unguardedDirect)
        assertFalse("Expected unguarded direct if two-pane split to fail guardrail", violations.isEmpty())
    }

    @Test
    fun scannerAcceptsMovableTwoPaneContainerAndMovableListDetailContainer() {
        val guardedContainer =
            """
            @Composable
            fun GuardedScreen() {
                BoxWithConstraints {
                    val isExpanded = windowLayoutClass.canUseInternalTwoPaneSplitInPane(maxWidth, splitSelection)
                    MovableTwoPaneContainer(
                        useTwoPane = isExpanded,
                        layoutKey = isExpanded,
                        primaryContent = primaryPane,
                        secondaryContent = secondaryPane,
                    )
                }
            }
            """.trimIndent()

        val guardedListDetail =
            """
            @Composable
            fun GuardedListDetailScreen() {
                BoxWithConstraints {
                    val isExpanded = windowLayoutClass.canUseInternalTwoPaneSplit(maxWidth, splitSelection, false)
                    MovableListDetailContainer(
                        useTwoPane = isExpanded,
                        showDetail = selected != null,
                        onDismissDetail = {},
                        detailSheetTitle = "Detail",
                        layoutKey = isExpanded,
                        primaryContent = listPane,
                        detailContent = detailPane,
                    )
                }
            }
            """.trimIndent()

        assertTrue(
            ResponsiveTwoPaneMovableScanner.scanUiSource("GuardedScreen.kt", guardedContainer).isEmpty(),
        )
        assertTrue(
            ResponsiveTwoPaneMovableScanner.scanUiSource("GuardedListDetailScreen.kt", guardedListDetail).isEmpty(),
        )
    }

    @Test
    fun scannerFlagsUnguardedRootLoginSplitMode() {
        val unguardedRoot =
            """
            if (loginSplitMode == SplitCockpitMode.DESKTOP_FLOATERS) {
                DesktopOverlayModalContainer(paneTitle = "Login") {
                    LoginScreen(host)
                }
            } else {
                LoginScreen(host)
            }
            """.trimIndent()

        val violations = ResponsiveTwoPaneMovableScanner.scanRootLoginSplit(unguardedRoot)
        assertFalse("Expected unguarded Root LoginScreen split to fail guardrail", violations.isEmpty())
    }

    @Test
    fun scannerFlagsUnguardedShouldFoldSearchFilterHeaderIntoListBranching() {
        val unguardedSearchScreen =
            """
            @Composable
            fun SampleSearchScreen() {
                BoxWithConstraints {
                    val foldHeader = shouldFoldSearchFilterHeaderIntoList(maxHeight, currentEffectiveFontScale())
                    if (foldHeader) {
                        LazyColumn {
                            item { SearchHeader() }
                        }
                    } else {
                        Column {
                            SearchHeader()
                            LazyColumn { }
                        }
                    }
                }
            }
            """.trimIndent()

        val violations = ResponsiveTwoPaneMovableScanner.scanFoldableSearchHeaderSource(
            "SampleSearchScreen.kt",
            unguardedSearchScreen,
        )
        assertFalse("Expected unguarded shouldFoldSearchFilterHeaderIntoList branching to fail guardrail", violations.isEmpty())
    }

    @Test
    fun scannerAcceptsMovableFoldableHeaderListForSearchFilterHeader() {
        val guardedSearchScreen =
            """
            @Composable
            fun GuardedSearchScreen() {
                BoxWithConstraints {
                    val foldHeader = shouldFoldSearchFilterHeaderIntoList(maxHeight, currentEffectiveFontScale())
                    MovableFoldableHeaderList(
                        foldHeaderIntoList = foldHeader,
                        headerContent = { SearchHeader() },
                    ) {
                        items(entries) { RowItem(it) }
                    }
                }
            }
            """.trimIndent()

        val violations = ResponsiveTwoPaneMovableScanner.scanFoldableSearchHeaderSource(
            "GuardedSearchScreen.kt",
            guardedSearchScreen,
        )
        assertTrue("Expected MovableFoldableHeaderList usage to satisfy guardrail", violations.isEmpty())
    }

    @Test
    fun scannerFlagsUnguardedIsCompactHeightAndPostureSplits() {
        val compactHeightSource =
            """
            @Composable
            fun CompactHeightSplitScreen(isCompactHeight: Boolean) {
                if (isCompactHeight) {
                    Row(Modifier.fillMaxSize()) {
                        primaryPane(Modifier.weight(1f))
                        secondaryPane(Modifier.weight(1f))
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        primaryPane(Modifier.fillMaxWidth())
                        secondaryPane(Modifier.fillMaxWidth())
                    }
                }
            }
            """.trimIndent()

        val postureFlagSource =
            """
            @Composable
            fun PostureSplitScreen(postureKind: DevicePostureKind) {
                val isBook = postureKind == DevicePostureKind.BOOK
                if (isBook) {
                    Row(Modifier.fillMaxSize()) {
                        primaryPane(Modifier.weight(1f))
                        secondaryPane(Modifier.weight(1f))
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        primaryPane(Modifier.fillMaxWidth())
                        secondaryPane(Modifier.fillMaxWidth())
                    }
                }
            }
            """.trimIndent()

        val compactViolations = ResponsiveTwoPaneMovableScanner.scanUiSource(
            "CompactHeightSplitScreen.kt",
            compactHeightSource,
        )
        assertFalse("Expected unguarded isCompactHeight split to fail guardrail", compactViolations.isEmpty())

        val postureViolations = ResponsiveTwoPaneMovableScanner.scanUiSource(
            "PostureSplitScreen.kt",
            postureFlagSource,
        )
        assertFalse("Expected unguarded posture-driven split to fail guardrail", postureViolations.isEmpty())
    }

    @Test
    fun scannerFlagsInnerBranchSplitEvenWhenOuterComposableUsesMovableContainer() {
        val nestedUnguardedSource =
            """
            @Composable
            fun OuterGuardedInnerUnguardedScreen(isCompactHeight: Boolean) {
                BoxWithConstraints {
                    val isExpanded = windowLayoutClass.canUseInternalTwoPaneSplitInPane(maxWidth, splitSelection)
                    MovableTwoPaneContainer(
                        useTwoPane = isExpanded,
                        layoutKey = isExpanded,
                        primaryContent = { mod ->
                            if (isCompactHeight) {
                                Row(mod) {
                                    Text("A")
                                }
                            } else {
                                Column(mod) {
                                    Text("A")
                                }
                            }
                        },
                        secondaryContent = { mod -> Box(mod) },
                    )
                }
            }
            """.trimIndent()

        val violations = ResponsiveTwoPaneMovableScanner.scanUiSource(
            "OuterGuardedInnerUnguardedScreen.kt",
            nestedUnguardedSource,
        )
        assertFalse(
            "Expected unguarded inner branch inside MovableTwoPaneContainer slot to fail guardrail",
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerFlagsMissingExplicitLayoutKeyOnMovableContainers() {
        val missingKeyTwoPane =
            """
            @Composable
            fun MissingKeyTwoPaneScreen(isExpanded: Boolean) {
                MovableTwoPaneContainer(
                    useTwoPane = isExpanded,
                    primaryContent = { mod -> Box(mod) },
                    secondaryContent = { mod -> Box(mod) },
                )
            }
            """.trimIndent()

        val missingKeyListDetail =
            """
            @Composable
            fun MissingKeyListDetailScreen(isExpanded: Boolean) {
                MovableListDetailContainer(
                    useTwoPane = isExpanded,
                    showDetail = true,
                    onDismissDetail = {},
                    detailSheetTitle = "Detail",
                    primaryContent = { mod -> Box(mod) },
                    detailContent = { mod -> Box(mod) },
                )
            }
            """.trimIndent()

        val twoPaneViolations = ResponsiveTwoPaneMovableScanner.scanUiSource(
            "MissingKeyTwoPaneScreen.kt",
            missingKeyTwoPane,
        )
        assertTrue(
            "Expected missing layoutKey violation on MovableTwoPaneContainer, got: $twoPaneViolations",
            twoPaneViolations.any { it.contains("MovableTwoPaneContainer") && it.contains("layoutKey") },
        )

        val listDetailViolations = ResponsiveTwoPaneMovableScanner.scanUiSource(
            "MissingKeyListDetailScreen.kt",
            missingKeyListDetail,
        )
        assertTrue(
            "Expected missing layoutKey violation on MovableListDetailContainer, got: $listDetailViolations",
            listDetailViolations.any { it.contains("MovableListDetailContainer") && it.contains("layoutKey") },
        )
    }

    @Test
    fun scannerFlagsUnguardedNonDefaultTwoColumnVariableName() {
        val sheetSpecDirectSource =
            """
            @Composable
            fun ContactSheetLikeStudio(sheetSpec: AdaptiveSheetSpec) {
                if (sheetSpec.twoColumn) {
                    Row(Modifier.fillMaxWidth()) {
                        PreviewPane(Modifier.weight(1f))
                        ControlsPane(Modifier.weight(1f))
                    }
                } else {
                    Column(Modifier.fillMaxWidth()) {
                        PreviewPane(Modifier.fillMaxWidth())
                        ControlsPane(Modifier.fillMaxWidth())
                    }
                }
            }
            """.trimIndent()

        val sheetSpecFlagSource =
            """
            @Composable
            fun CustomSpecFlagStudio(customSpec: AdaptiveSheetSpec) {
                val useTwoCol = customSpec.twoColumn
                if (useTwoCol) {
                    Row(Modifier.fillMaxWidth()) {
                        PreviewPane(Modifier.weight(1f))
                        ControlsPane(Modifier.weight(1f))
                    }
                } else {
                    Column(Modifier.fillMaxWidth()) {
                        PreviewPane(Modifier.fillMaxWidth())
                        ControlsPane(Modifier.fillMaxWidth())
                    }
                }
            }
            """.trimIndent()

        val directViolations = ResponsiveTwoPaneMovableScanner.scanUiSource(
            "ContactSheetLikeStudio.kt",
            sheetSpecDirectSource,
        )
        assertFalse(
            "Expected unguarded sheetSpec.twoColumn direct branch to fail guardrail",
            directViolations.isEmpty(),
        )

        val flagViolations = ResponsiveTwoPaneMovableScanner.scanUiSource(
            "CustomSpecFlagStudio.kt",
            sheetSpecFlagSource,
        )
        assertFalse(
            "Expected unguarded customSpec.twoColumn flag branch to fail guardrail",
            flagViolations.isEmpty(),
        )
    }

    @Test
    fun scannerFlagsUnguardedLocalTwoColumnPropertySplit() {
        val unguardedSheetSpecSplit =
            """
            @Composable
            fun SampleContactSheet(sheetSpec: AdaptiveSheetSpec) {
                Column(Modifier.fillMaxWidth()) {
                    if (sheetSpec.twoColumn) {
                        Row(Modifier.fillMaxWidth()) {
                            PreviewPane(Modifier.weight(1.1f))
                            ControlsPane(Modifier.weight(0.9f))
                        }
                    } else {
                        PreviewPane(Modifier.fillMaxWidth())
                        ControlsPane(Modifier.fillMaxWidth())
                    }
                }
            }
            """.trimIndent()

        val violations = ResponsiveTwoPaneMovableScanner.scanUiSource(
            "SampleContactSheet.kt",
            unguardedSheetSpecSplit,
        )
        assertFalse(
            "Expected unguarded sheetSpec.twoColumn split to fail guardrail",
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerFlagsWidthBranchedThemedTextFieldAndAcceptsMovableReflow() {
        val directWidthBranchedInput =
            """
            @Composable
            fun DirectBranchedInput() {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (rememberShouldUseExpandedInlineRow(containerWidth = maxWidth, minInlineWidth = 320.dp)) {
                        Row(Modifier.fillMaxWidth()) {
                            ThemedTextField(value = "", onValueChange = {}, modifier = Modifier.weight(1f))
                            ThemedButton(onClick = {}) { Text("Apply") }
                        }
                    } else {
                        Column(Modifier.fillMaxWidth()) {
                            ThemedTextField(value = "", onValueChange = {}, modifier = Modifier.fillMaxWidth())
                            ThemedButton(onClick = {}) { Text("Apply") }
                        }
                    }
                }
            }
            """.trimIndent()

        val lambdaWidthBranchedInput =
            """
            @Composable
            fun LambdaBranchedInput(fontScale: Float) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val isCompact = isCompactActionBarSpace(maxWidth, fontScale)
                    val searchField: @Composable (Modifier) -> Unit = { mod ->
                        ThemedTextField(value = "", onValueChange = {}, modifier = mod)
                    }
                    if (isCompact) {
                        Column(Modifier.fillMaxWidth()) {
                            searchField(Modifier.fillMaxWidth())
                        }
                    } else {
                        Row(Modifier.fillMaxWidth()) {
                            searchField(Modifier.weight(1f))
                        }
                    }
                }
            }
            """.trimIndent()

        val guardedMovableReflowInput =
            """
            @Composable
            fun GuardedReflowInput(fontScale: Float) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val isCompact = isCompactActionBarSpace(maxWidth, fontScale)
                    MovableReflowRowOrColumn(
                        useRow = !isCompact,
                        primaryContent = { mod ->
                            ThemedTextField(value = "", onValueChange = {}, modifier = mod)
                        },
                        secondaryContent = { mod ->
                            ThemedButton(onClick = {}, modifier = mod) { Text("Apply") }
                        },
                    )
                }
            }
            """.trimIndent()

        assertFalse(
            "Expected direct width-branched ThemedTextField to fail guardrail",
            ResponsiveTwoPaneMovableScanner.scanUiSource("DirectBranchedInput.kt", directWidthBranchedInput).isEmpty(),
        )
        assertFalse(
            "Expected non-movable lambda width-branched ThemedTextField to fail guardrail",
            ResponsiveTwoPaneMovableScanner.scanUiSource("LambdaBranchedInput.kt", lambdaWidthBranchedInput).isEmpty(),
        )
        assertTrue(
            "Expected MovableReflowRowOrColumn to satisfy width-branched text field guardrail",
            ResponsiveTwoPaneMovableScanner.scanUiSource("GuardedReflowInput.kt", guardedMovableReflowInput).isEmpty(),
        )
    }

    @Test
    fun scannerFlagsDuplicatedRememberScrollStateAndAcceptsHoistedScrollState() {
        val duplicatedScrollState =
            """
            @Composable
            fun DuplicatedScrollScreen(isCompactPortrait: Boolean) {
                val scrollModifier = if (isCompactPortrait) {
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                } else {
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                }
                Column(modifier = scrollModifier) {
                    Text("Body")
                }
            }
            """.trimIndent()

        val hoistedScrollState =
            """
            @Composable
            fun HoistedScrollScreen(isCompactPortrait: Boolean) {
                val scrollState = rememberScrollState()
                val scrollModifier = if (isCompactPortrait) {
                    Modifier.fillMaxWidth().verticalScroll(scrollState)
                } else {
                    Modifier.fillMaxWidth().verticalScroll(scrollState)
                }
                Column(modifier = scrollModifier) {
                    Text("Body")
                }
            }
            """.trimIndent()

        assertFalse(
            "Expected duplicated rememberScrollState() in if/else to fail guardrail",
            ResponsiveTwoPaneMovableScanner.scanUiSource("DuplicatedScrollScreen.kt", duplicatedScrollState).isEmpty(),
        )
        assertTrue(
            "Expected hoisted rememberScrollState() to satisfy guardrail",
            ResponsiveTwoPaneMovableScanner.scanUiSource("HoistedScrollScreen.kt", hoistedScrollState).isEmpty(),
        )
    }

    @Test
    fun scannerFlagsUnguardedWhenPostureSwapAndAcceptsAllBranchMovableWhen() {
        val unguardedWhen =
            """
            @Composable
            fun PostureWhenScreen(postureKind: DevicePostureKind) {
                when (postureKind) {
                    DevicePostureKind.BOOK -> {
                        Row(Modifier.fillMaxSize()) {
                            PrimaryPane()
                            SecondaryPane()
                        }
                    }
                    DevicePostureKind.TABLETOP -> {
                        Column(Modifier.fillMaxSize()) {
                            PrimaryPane()
                            SecondaryPane()
                        }
                    }
                    else -> {
                        Column(Modifier.fillMaxSize()) {
                            PrimaryPane()
                        }
                    }
                }
            }
            """.trimIndent()

        val guardedWhen =
            """
            @Composable
            fun GuardedPostureWhenScreen(postureKind: DevicePostureKind) {
                val primarySlot = remember { movableContentOf { PrimaryPane() } }
                when (postureKind) {
                    DevicePostureKind.BOOK -> {
                        Row(Modifier.fillMaxSize()) { primarySlot() }
                    }
                    DevicePostureKind.TABLETOP -> {
                        Column(Modifier.fillMaxSize()) { primarySlot() }
                    }
                    else -> {
                        Column(Modifier.fillMaxSize()) { primarySlot() }
                    }
                }
            }
            """.trimIndent()

        assertFalse(
            "Expected unguarded when(postureKind) swap to fail guardrail",
            ResponsiveTwoPaneMovableScanner.scanUiSource("PostureWhenScreen.kt", unguardedWhen).isEmpty(),
        )
        assertTrue(
            "Expected all-branch movable when(postureKind) swap to pass guardrail",
            ResponsiveTwoPaneMovableScanner.scanUiSource("GuardedPostureWhenScreen.kt", guardedWhen).isEmpty(),
        )
    }

    @Test
    fun scannerFlagsPartialMovableGuardAndSingleBranchContainerSwap() {
        val partialMovableGuard =
            """
            @Composable
            fun PartialMovableScreen(postureKind: DevicePostureKind) {
                val slot = remember { movableContentOf { PrimaryPane() } }
                if (postureKind == DevicePostureKind.BOOK) {
                    Row(Modifier.fillMaxSize()) { slot() }
                } else {
                    Column(Modifier.fillMaxSize()) { PrimaryPane() }
                }
            }
            """.trimIndent()

        val singleBranchContainerSwap =
            """
            @Composable
            fun SingleBranchContainerScreen(isCompactHeight: Boolean) {
                if (isCompactHeight) {
                    Row(Modifier.fillMaxSize()) {
                        PrimaryPane()
                    }
                } else {
                    PrimaryPane()
                }
            }
            """.trimIndent()

        assertFalse(
            "Expected partial movable guard (only one branch guarded) to fail guardrail",
            ResponsiveTwoPaneMovableScanner.scanUiSource("PartialMovableScreen.kt", partialMovableGuard).isEmpty(),
        )
        assertFalse(
            "Expected non-twoColumn split with container in one branch to fail guardrail",
            ResponsiveTwoPaneMovableScanner.scanUiSource("SingleBranchContainerScreen.kt", singleBranchContainerSwap).isEmpty(),
        )
    }

    @Test
    fun scannerFlagsStackedModifierScrollFlagMissingFromLayoutKeyAndAcceptsPairKey() {
        val missingUnifiedScrollInKey =
            """
            @Composable
            fun MissingScrollKeyDialog(twoColumn: Boolean, isUnifiedScroll: Boolean) {
                val scrollState = rememberScrollState()
                MovableTwoPaneContainer(
                    useTwoPane = twoColumn,
                    layoutKey = twoColumn,
                    stackedModifier = if (isUnifiedScroll) {
                        Modifier.fillMaxWidth()
                    } else {
                        Modifier.fillMaxWidth().verticalScroll(scrollState)
                    },
                    primaryContent = { mod -> Box(mod) },
                    secondaryContent = { mod -> Box(mod) },
                )
            }
            """.trimIndent()

        val missingScrollableBothInKey =
            """
            @Composable
            fun MissingScrollableBothPane(stackHorizontally: Boolean, useScrollableBoth: Boolean) {
                val bothScrollState = rememberScrollState()
                MovableTwoPaneContainer(
                    useTwoPane = stackHorizontally,
                    layoutKey = stackHorizontally,
                    stackedModifier = Modifier.fillMaxSize().then(
                        if (useScrollableBoth) {
                            Modifier.verticalScroll(bothScrollState)
                        } else {
                            Modifier
                        },
                    ),
                    primaryContent = { mod -> Box(mod) },
                    secondaryContent = { mod -> Box(mod) },
                )
            }
            """.trimIndent()

        val validPairKey =
            """
            @Composable
            fun ValidScrollKeyDialog(twoColumn: Boolean, isUnifiedScroll: Boolean) {
                val scrollState = rememberScrollState()
                MovableTwoPaneContainer(
                    useTwoPane = twoColumn,
                    layoutKey = Pair(twoColumn, isUnifiedScroll),
                    stackedModifier = if (isUnifiedScroll) {
                        Modifier.fillMaxWidth()
                    } else {
                        Modifier.fillMaxWidth().verticalScroll(scrollState)
                    },
                    primaryContent = { mod -> Box(mod) },
                    secondaryContent = { mod -> Box(mod) },
                )
            }
            """.trimIndent()

        val unifiedViolations = ResponsiveTwoPaneMovableScanner.scanUiSource(
            "MissingScrollKeyDialog.kt",
            missingUnifiedScrollInKey,
        )
        assertTrue(
            "Expected missing isUnifiedScroll flag in layoutKey violation, got: $unifiedViolations",
            unifiedViolations.any { it.contains("isUnifiedScroll") && it.contains("layoutKey") },
        )

        val bothViolations = ResponsiveTwoPaneMovableScanner.scanUiSource(
            "MissingScrollableBothPane.kt",
            missingScrollableBothInKey,
        )
        assertTrue(
            "Expected missing useScrollableBoth flag in layoutKey violation, got: $bothViolations",
            bothViolations.any { it.contains("useScrollableBoth") && it.contains("layoutKey") },
        )

        val validViolations = ResponsiveTwoPaneMovableScanner.scanUiSource(
            "ValidScrollKeyDialog.kt",
            validPairKey,
        )
        assertTrue(
            "Expected Pair(twoColumn, isUnifiedScroll) to satisfy guardrail, got: $validViolations",
            validViolations.isEmpty(),
        )
    }

    @Test
    fun scannerFlagsMissingExplicitLayoutKeyOnMovableTwoPaneLayout() {
        val missingKeyLayout =
            """
            @Composable
            fun MissingKeyLayoutScreen(isExpanded: Boolean) {
                MovableTwoPaneLayout(
                    primaryContent = { mod -> Box(mod) },
                    secondaryContent = { mod -> Box(mod) },
                ) { primary, secondary ->
                    if (isExpanded) {
                        Row(Modifier.fillMaxSize()) {
                            primary(Modifier.weight(1f))
                            secondary(Modifier.weight(1f))
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            primary(Modifier.fillMaxWidth())
                            secondary(Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            """.trimIndent()

        val guardedLayout =
            """
            @Composable
            fun GuardedLayoutScreen(isExpanded: Boolean) {
                MovableTwoPaneLayout(
                    primaryContent = { mod -> Box(mod) },
                    secondaryContent = { mod -> Box(mod) },
                    layoutKey = isExpanded,
                ) { primary, secondary ->
                    if (isExpanded) {
                        Row(Modifier.fillMaxSize()) {
                            primary(Modifier.weight(1f))
                            secondary(Modifier.weight(1f))
                        }
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            primary(Modifier.fillMaxWidth())
                            secondary(Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            """.trimIndent()

        val missingViolations = ResponsiveTwoPaneMovableScanner.scanUiSource(
            "MissingKeyLayoutScreen.kt",
            missingKeyLayout,
        )
        assertTrue(
            "Expected missing layoutKey violation on MovableTwoPaneLayout, got: $missingViolations",
            missingViolations.any { it.contains("MovableTwoPaneLayout") && it.contains("layoutKey") },
        )
        assertTrue(
            "Expected MovableTwoPaneLayout with explicit layoutKey to pass guardrail",
            ResponsiveTwoPaneMovableScanner.scanUiSource("GuardedLayoutScreen.kt", guardedLayout).isEmpty(),
        )
    }

    @Test
    fun scannerFlagsDuplicatedLazyListAndLazyGridStatesAndAcceptsHoistedStates() {
        val duplicatedLazyList =
            """
            @Composable
            fun DuplicatedLazyListScreen(isWide: Boolean) {
                if (isWide) {
                    LazyColumn(state = rememberLazyListState()) {
                        item { Text("Wide") }
                    }
                } else {
                    LazyColumn(state = rememberLazyListState()) {
                        item { Text("Narrow") }
                    }
                }
            }
            """.trimIndent()

        val duplicatedLazyGrid =
            """
            @Composable
            fun DuplicatedLazyGridScreen(isWide: Boolean) {
                if (isWide) {
                    LazyVerticalGrid(columns = GridCells.Fixed(2), state = rememberLazyGridState()) {
                        item { Text("Wide") }
                    }
                } else {
                    LazyVerticalGrid(columns = GridCells.Fixed(1), state = rememberLazyGridState()) {
                        item { Text("Narrow") }
                    }
                }
            }
            """.trimIndent()

        val hoistedLazyStates =
            """
            @Composable
            fun HoistedLazyStatesScreen(isWide: Boolean) {
                val listState = rememberLazyListState()
                val gridState = rememberLazyGridState()
                if (isWide) {
                    LazyVerticalGrid(columns = GridCells.Fixed(2), state = gridState) {
                        item { Text("Wide") }
                    }
                } else {
                    LazyColumn(state = listState) {
                        item { Text("Narrow") }
                    }
                }
            }
            """.trimIndent()

        val listViolations = ResponsiveTwoPaneMovableScanner.scanUiSource("DuplicatedLazyListScreen.kt", duplicatedLazyList)
        assertTrue(
            "Expected duplicated rememberLazyListState() to fail guardrail, got: $listViolations",
            listViolations.any { it.contains("rememberLazyListState()") },
        )
        val gridViolations = ResponsiveTwoPaneMovableScanner.scanUiSource("DuplicatedLazyGridScreen.kt", duplicatedLazyGrid)
        assertTrue(
            "Expected duplicated rememberLazyGridState() to fail guardrail, got: $gridViolations",
            gridViolations.any { it.contains("rememberLazyGridState()") },
        )
        assertTrue(
            "Expected hoisted lazy scroll states to satisfy guardrail",
            ResponsiveTwoPaneMovableScanner.scanUiSource("HoistedLazyStatesScreen.kt", hoistedLazyStates).isEmpty(),
        )
    }

    @Test
    fun scannerFlagsBasicTextFieldThemedSearchTextFieldAndFoldablePostureFlags() {
        val basicTextFieldBranch =
            """
            @Composable
            fun BasicTextFieldBranchScreen(isBook: Boolean) {
                if (isBook) {
                    Row(Modifier.fillMaxWidth()) {
                        BasicTextField(value = "", onValueChange = {}, modifier = Modifier.weight(1f))
                    }
                } else {
                    Column(Modifier.fillMaxWidth()) {
                        BasicTextField(value = "", onValueChange = {}, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            """.trimIndent()

        val themedSearchBranch =
            """
            @Composable
            fun ThemedSearchBranchScreen(isCompact: Boolean) {
                if (isCompact) {
                    Column(Modifier.fillMaxWidth()) {
                        ThemedSearchTextField(value = "", onValueChange = {}, modifier = Modifier.fillMaxWidth())
                    }
                } else {
                    Row(Modifier.fillMaxWidth()) {
                        ThemedSearchTextField(value = "", onValueChange = {}, modifier = Modifier.weight(1f))
                    }
                }
            }
            """.trimIndent()

        val isTwoPaneBranch =
            """
            @Composable
            fun IsTwoPaneBranchScreen(isTwoPane: Boolean) {
                if (isTwoPane) {
                    Row(Modifier.fillMaxSize()) {
                        PrimaryPane()
                        SecondaryPane()
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        PrimaryPane()
                        SecondaryPane()
                    }
                }
            }
            """.trimIndent()

        val isTabletopBranch =
            """
            @Composable
            fun IsTabletopBranchScreen(isTabletop: Boolean) {
                if (isTabletop) {
                    Column(Modifier.fillMaxSize()) {
                        PrimaryPane()
                        SecondaryPane()
                    }
                } else {
                    Row(Modifier.fillMaxSize()) {
                        PrimaryPane()
                        SecondaryPane()
                    }
                }
            }
            """.trimIndent()

        assertFalse(
            "Expected width/posture-branched BasicTextField and isBook split to fail guardrail",
            ResponsiveTwoPaneMovableScanner.scanUiSource("BasicTextFieldBranchScreen.kt", basicTextFieldBranch).isEmpty(),
        )
        assertFalse(
            "Expected width-branched ThemedSearchTextField to fail guardrail",
            ResponsiveTwoPaneMovableScanner.scanUiSource("ThemedSearchBranchScreen.kt", themedSearchBranch).isEmpty(),
        )
        assertFalse(
            "Expected unguarded isTwoPane split to fail guardrail",
            ResponsiveTwoPaneMovableScanner.scanUiSource("IsTwoPaneBranchScreen.kt", isTwoPaneBranch).isEmpty(),
        )
        assertFalse(
            "Expected unguarded isTabletop split to fail guardrail",
            ResponsiveTwoPaneMovableScanner.scanUiSource("IsTabletopBranchScreen.kt", isTabletopBranch).isEmpty(),
        )
    }
}
