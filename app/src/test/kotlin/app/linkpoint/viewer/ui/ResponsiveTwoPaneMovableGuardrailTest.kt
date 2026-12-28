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
}
