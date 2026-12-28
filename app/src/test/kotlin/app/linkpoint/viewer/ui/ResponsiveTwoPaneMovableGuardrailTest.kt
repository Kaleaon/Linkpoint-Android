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
    fun scannerFlagsUnguardedLocalTwoColumnPropertySplit() {
        val unguardedSheetSpecSplit =
            """
            @Composable
            fun SampleStudioSheet(sheetSpec: AdaptiveSheetSpec) {
                Column {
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
            "SampleStudioSheet.kt",
            unguardedSheetSpecSplit,
        )
        assertFalse(
            "Expected unguarded sheetSpec.twoColumn split to fail guardrail",
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerFlagsUnguardedWidthBranchedThemedTextField() {
        val directWidthBranchedField =
            """
            @Composable
            fun WidthBranchedFieldScreen() {
                BoxWithConstraints {
                    if (rememberShouldUseExpandedInlineRow(containerWidth = maxWidth, minInlineWidth = 320.dp)) {
                        Row(Modifier.fillMaxWidth()) {
                            ThemedTextField(value = "", onValueChange = {})
                            ThemedButton(onClick = {}) { Text("Apply") }
                        }
                    } else {
                        Column(Modifier.fillMaxWidth()) {
                            ThemedTextField(value = "", onValueChange = {})
                            ThemedButton(onClick = {}) { Text("Apply") }
                        }
                    }
                }
            }
            """.trimIndent()

        val lambdaWidthBranchedField =
            """
            @Composable
            fun LambdaWidthBranchedFieldScreen(fontScale: Float) {
                BoxWithConstraints {
                    val isCompactControls = isCompactActionBarSpace(maxWidth, fontScale)
                    val searchField: @Composable (Modifier) -> Unit = { mod ->
                        ThemedTextField(value = "", onValueChange = {}, modifier = mod)
                    }
                    if (isCompactControls) {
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

        val directViolations = ResponsiveTwoPaneMovableScanner.scanUiSource(
            "WidthBranchedFieldScreen.kt",
            directWidthBranchedField,
        )
        assertTrue(
            "Expected direct width-branched ThemedTextField to fail guardrail, got: $directViolations",
            directViolations.any { it.contains("ThemedTextField") },
        )

        val lambdaViolations = ResponsiveTwoPaneMovableScanner.scanUiSource(
            "LambdaWidthBranchedFieldScreen.kt",
            lambdaWidthBranchedField,
        )
        assertTrue(
            "Expected local-lambda width-branched ThemedTextField to fail guardrail, got: $lambdaViolations",
            lambdaViolations.any { it.contains("ThemedTextField") },
        )
    }

    @Test
    fun scannerFlagsDuplicatedRememberScrollStateAcrossResponsiveBranch() {
        val duplicatedScrollSource =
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

        val violations = ResponsiveTwoPaneMovableScanner.scanUiSource(
            "DuplicatedScrollScreen.kt",
            duplicatedScrollSource,
        )
        assertTrue(
            "Expected duplicated rememberScrollState() in responsive branch to fail guardrail, got: $violations",
            violations.any { it.contains("rememberScrollState()") },
        )
    }

    @Test
    fun scannerAcceptsMovableAdaptiveReflowPrimitivesAndHoistedScrollState() {
        val cleanSource =
            """
            @Composable
            fun CleanResponsiveScreen(isCompactPortrait: Boolean, items: List<String>) {
                val scrollState = rememberScrollState()
                val scrollModifier = if (isCompactPortrait) {
                    Modifier.fillMaxWidth().verticalScroll(scrollState)
                } else {
                    Modifier.fillMaxWidth().verticalScroll(scrollState)
                }
                Column(modifier = scrollModifier) {
                    BoxWithConstraints {
                        val useRow = rememberShouldUseExpandedInlineRow(maxWidth, 320.dp)
                        MovableAdaptiveReflowRow(
                            useRowLayout = useRow,
                            primaryContent = { mod -> ThemedTextField(value = "", onValueChange = {}, modifier = mod) },
                            secondaryContent = { mod -> ThemedButton(onClick = {}, modifier = mod) { Text("Go") } },
                        )
                        MovableAdaptiveReflowGroup(
                            items = items,
                            useRowLayout = useRow,
                            key = { it },
                        ) { item, mod ->
                            ThemedTextField(value = item, onValueChange = {}, modifier = mod)
                        }
                    }
                }
            }
            """.trimIndent()

        val violations = ResponsiveTwoPaneMovableScanner.scanUiSource(
            "CleanResponsiveScreen.kt",
            cleanSource,
        )
        assertTrue("Expected clean movable reflow screen to pass guardrail, got: $violations", violations.isEmpty())
    }
}
