package app.linkpoint.viewer.ui

import app.linkpoint.viewer.CompactChromeLazyScrollGuardrailScanner
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fast JVM static CI guardrail enforcing that [ThemedToolPanel] and [ThemedBottomSheet] shells
 * with `compactHeightScrollAdaptive = true` (the default) never wrap an unguarded `LazyColumn`
 * or `LazyVerticalGrid` that would throw `IllegalStateException` under unified vertical scroll.
 */
class CompactChromeLazyScrollGuardrailTest {

    @Test
    fun repositoryMeetsCompactChromeLazyScrollGuardrail() {
        val report = CompactChromeLazyScrollGuardrailScanner.scanRepository()
        assertTrue(report.formatFailures(), report.isClean)
    }

    @Test
    fun scannerFlagsUnguardedLazyColumnInThemedToolPanel() {
        val source =
            """
            @Composable
            fun BadPanel() {
                ThemedToolPanel(title = "Bad") {
                    LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                        item { Text("Row") }
                    }
                }
            }
            """.trimIndent()

        val violations = CompactChromeLazyScrollGuardrailScanner.scanUiSource("BadPanel.kt", source)
        assertFalse("Expected unguarded LazyColumn inside ThemedToolPanel to fail", violations.isEmpty())
    }

    @Test
    fun scannerFlagsUnguardedLazyVerticalGridInThemedToolPanel() {
        val source =
            """
            @Composable
            fun BadGridPanel() {
                ThemedToolPanel(title = "Bad Grid") {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 120.dp),
                        modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    ) {
                        item { Text("Tile") }
                    }
                }
            }
            """.trimIndent()

        val violations = CompactChromeLazyScrollGuardrailScanner.scanUiSource("BadGridPanel.kt", source)
        assertFalse("Expected unguarded LazyVerticalGrid inside ThemedToolPanel to fail", violations.isEmpty())
    }

    @Test
    fun scannerFlagsUnguardedLazyColumnInThemedBottomSheet() {
        val source =
            """
            @Composable
            fun BadSheet(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    title = "Bad Sheet",
                    scrollableBody = false,
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                ) {
                    LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        item { Text("Row") }
                    }
                }
            }
            """.trimIndent()

        val violations = CompactChromeLazyScrollGuardrailScanner.scanUiSource("BadSheet.kt", source)
        assertFalse("Expected unguarded LazyColumn inside ThemedBottomSheet to fail", violations.isEmpty())
    }

    @Test
    fun scannerFlagsUnguardedLazyColumnInSameFileHelperCalledBySheet() {
        val source =
            """
            @Composable
            fun OuterSheet(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    title = "Outer",
                    scrollableBody = false,
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                ) {
                    InnerBrowserContent()
                }
            }

            @Composable
            private fun InnerBrowserContent() {
                LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                    item { Text("Row") }
                }
            }
            """.trimIndent()

        val violations = CompactChromeLazyScrollGuardrailScanner.scanUiSource("OuterSheet.kt", source)
        assertFalse("Expected unguarded LazyColumn in helper called by ThemedBottomSheet to fail", violations.isEmpty())
    }

    @Test
    fun scannerAcceptsAdaptivePrimitivesAndBoundedLazyModifiers() {
        val adaptiveListAndGrid =
            """
            @Composable
            fun GoodAdaptivePanel(items: List<String>) {
                ThemedToolPanel(title = "Good") {
                    CompactChromeAdaptiveList(items = items) { Text(it) }
                    CompactChromeAdaptiveGrid(
                        sections = listOf(CompactChromeAdaptiveGridSection("a", items, { it })),
                        minCellSize = 120.dp,
                    ) { Text(it) }
                }
            }
            """.trimIndent()

        val boundedLazy =
            """
            @Composable
            fun GoodBoundedSheet(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    title = "Bounded",
                    scrollableBody = false,
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .adaptiveSheetListHeight(columnScope = this, phoneMaxHeight = 280.dp),
                    ) {
                        item { Text("Row") }
                    }
                }
            }
            """.trimIndent()

        val unifiedBranch =
            """
            @Composable
            fun GoodBranchSheet(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    title = "Branch",
                    scrollableBody = false,
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                ) {
                    val unified = LocalCompactChromeUnifiedScroll.current
                    if (unified) {
                        Column { Text("Row") }
                    } else {
                        LazyColumn(modifier = Modifier.weight(1f)) {
                            item { Text("Row") }
                        }
                    }
                }
            }
            """.trimIndent()

        val optOutAdaptive =
            """
            @Composable
            fun OptOutPanel() {
                ThemedToolPanel(
                    title = "OptOut",
                    compactHeightScrollAdaptive = false,
                ) {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        item { Text("Row") }
                    }
                }
            }
            """.trimIndent()

        assertTrue(CompactChromeLazyScrollGuardrailScanner.scanUiSource("GoodAdaptivePanel.kt", adaptiveListAndGrid).isEmpty())
        assertTrue(CompactChromeLazyScrollGuardrailScanner.scanUiSource("GoodBoundedSheet.kt", boundedLazy).isEmpty())
        assertTrue(CompactChromeLazyScrollGuardrailScanner.scanUiSource("GoodBranchSheet.kt", unifiedBranch).isEmpty())
        assertTrue(CompactChromeLazyScrollGuardrailScanner.scanUiSource("OptOutPanel.kt", optOutAdaptive).isEmpty())
    }

    @Test
    fun scannerFlagsUnguardedLazyColumnInThemedDialog() {
        val source =
            """
            @Composable
            fun BadDialog(onDismiss: () -> Unit) {
                ThemedDialog(
                    onDismissRequest = onDismiss,
                    title = "Bad Dialog",
                    scrollableBody = false,
                ) {
                    LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                        item { Text("Row") }
                    }
                }
            }
            """.trimIndent()

        val violations = CompactChromeLazyScrollGuardrailScanner.scanUiSource("BadDialog.kt", source)
        assertFalse("Expected unguarded LazyColumn inside ThemedDialog to fail", violations.isEmpty())
    }

    @Test
    fun scannerFlagsCrossFileResponsiveLazyColumnHelperCalledBySheet() {
        val sources = linkedMapOf(
            "Sheet.kt" to """
                @Composable
                fun ChatSheet(onDismiss: () -> Unit) {
                    ThemedBottomSheet(
                        onDismissRequest = onDismiss,
                        title = "Chat",
                        scrollableBody = false,
                    ) {
                        TranscriptList(modifier = Modifier.weight(1f))
                    }
                }
            """.trimIndent(),
            "ChatTranscriptList.kt" to """
                @Composable
                fun TranscriptList(modifier: Modifier = Modifier) {
                    ResponsiveLazyColumn(modifier = modifier.fillMaxWidth()) {
                        item { Text("Msg") }
                    }
                }
            """.trimIndent(),
        )

        val violations = CompactChromeLazyScrollGuardrailScanner.scanUiSources(sources)
        assertFalse("Expected cross-file ResponsiveLazyColumn helper inside ThemedBottomSheet to fail", violations.isEmpty())
    }

    @Test
    fun scannerFlagsNestedVerticalScrollInScrollingThemedDialog() {
        val source =
            """
            @Composable
            fun NestedScrollDialog(onDismiss: () -> Unit) {
                ThemedDialog(
                    onDismissRequest = onDismiss,
                    title = "Nested Scroll",
                ) {
                    Column(modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                        Text("Item")
                    }
                }
            }
            """.trimIndent()

        val violations = CompactChromeLazyScrollGuardrailScanner.scanUiSource("NestedScrollDialog.kt", source)
        assertFalse("Expected nested verticalScroll inside scrolling ThemedDialog to fail", violations.isEmpty())
    }

    @Test
    fun scannerAcceptsUnifiedScrollGuardedThemedDialogAndNonScrollingDialogWithGuardedVerticalScroll() {
        val guardedDialog =
            """
            @Composable
            fun GoodDialog(onDismiss: () -> Unit, items: List<String>) {
                ThemedDialog(
                    onDismissRequest = onDismiss,
                    title = "Good Dialog",
                    scrollableBody = false,
                ) {
                    val unified = LocalCompactChromeUnifiedScroll.current
                    CompactChromeAdaptiveList(items = items) { Text(it) }
                    Column(
                        modifier = if (unified) {
                            Modifier.fillMaxWidth()
                        } else {
                            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                        },
                    ) {
                        Text("Details")
                    }
                }
            }
            """.trimIndent()

        val violations = CompactChromeLazyScrollGuardrailScanner.scanUiSource("GoodDialog.kt", guardedDialog)
        assertTrue("Expected guarded ThemedDialog to pass, got: $violations", violations.isEmpty())
    }

    @Test
    fun scannerFlagsUnguardedResponsiveLazyColumnAcrossCrossFileHelperChain() {
        val sources = mapOf(
            "PostDisconnectChatSheet.kt" to
                """
                @Composable
                internal fun PostDisconnectChatSheet(onDismiss: () -> Unit) {
                    ThemedBottomSheet(
                        onDismissRequest = onDismiss,
                        title = "Retained Chat",
                        scrollableBody = false,
                        archetype = AdaptiveSheetArchetype.CONTENT_READER,
                    ) {
                        TranscriptList(modifier = Modifier.fillMaxSize())
                    }
                }
                """.trimIndent(),
            "ChatTranscriptList.kt" to
                """
                @Composable
                internal fun TranscriptList(modifier: Modifier = Modifier) {
                    ResponsiveLazyColumn(modifier = Modifier.fillMaxSize()) {
                        item { Text("Message") }
                    }
                }
                """.trimIndent(),
        )

        val violations = CompactChromeLazyScrollGuardrailScanner.scanUiSources(sources)
        assertFalse(
            "Expected cross-file ResponsiveLazyColumn inside ThemedBottomSheet to fail",
            violations.isEmpty(),
        )
        assertTrue(
            "Expected violation to reference PostDisconnectChatSheet.kt and ChatTranscriptList.kt#TranscriptList; got: $violations",
            violations.any {
                it.contains("PostDisconnectChatSheet.kt") &&
                    it.contains("ChatTranscriptList.kt#TranscriptList") &&
                    it.contains("ResponsiveLazyColumn")
            },
        )
    }

    @Test
    fun scannerIgnoresCrossFileHelperWhenShellOptsOutOfCompactHeightScrollAdaptive() {
        val sources = mapOf(
            "SafeDisconnectSheet.kt" to
                """
                @Composable
                internal fun SafeDisconnectSheet(onDismiss: () -> Unit) {
                    ThemedBottomSheet(
                        onDismissRequest = onDismiss,
                        title = "Retained Chat",
                        scrollableBody = false,
                        compactHeightScrollAdaptive = false,
                    ) {
                        TranscriptList(modifier = Modifier.fillMaxSize())
                    }
                }
                """.trimIndent(),
            "ChatTranscriptList.kt" to
                """
                @Composable
                internal fun TranscriptList(modifier: Modifier = Modifier) {
                    ResponsiveLazyColumn(modifier = Modifier.fillMaxSize()) {
                        item { Text("Message") }
                    }
                }
                """.trimIndent(),
        )

        val violations = CompactChromeLazyScrollGuardrailScanner.scanUiSources(sources)
        assertTrue(
            "Expected compactHeightScrollAdaptive = false to allow cross-file ResponsiveLazyColumn; got: $violations",
            violations.isEmpty(),
        )
    }
}
