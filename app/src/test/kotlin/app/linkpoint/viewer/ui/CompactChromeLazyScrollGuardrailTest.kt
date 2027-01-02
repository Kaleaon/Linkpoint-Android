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

    @Test
    fun scannerFlagsUnguardedLazyColumnInThemedDialogAndAllowsOptOut() {
        val badDialog =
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

        val optOutDialog =
            """
            @Composable
            fun OptOutDialog(onDismiss: () -> Unit) {
                ThemedDialog(
                    onDismissRequest = onDismiss,
                    title = "OptOut Dialog",
                    scrollableBody = false,
                    compactHeightScrollAdaptive = false,
                ) {
                    LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                        item { Text("Row") }
                    }
                }
            }
            """.trimIndent()

        assertFalse(
            "Expected unguarded LazyColumn inside ThemedDialog to fail",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("BadDialog.kt", badDialog).isEmpty(),
        )
        assertTrue(
            "Expected compactHeightScrollAdaptive = false on ThemedDialog to pass",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("OptOutDialog.kt", optOutDialog).isEmpty(),
        )
    }

    @Test
    fun scannerFlagsCrossFileLazyHelperInsideThemedDialog() {
        val sources = mapOf(
            "FolderDialog.kt" to
                """
                @Composable
                fun FolderDialog(onDismiss: () -> Unit) {
                    ThemedDialog(
                        onDismissRequest = onDismiss,
                        title = "Folders",
                        scrollableBody = false,
                    ) {
                        SharedFolderList()
                    }
                }
                """.trimIndent(),
            "SharedFolderList.kt" to
                """
                @Composable
                fun SharedFolderList() {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        item { Text("Folder") }
                    }
                }
                """.trimIndent(),
        )

        val violations = CompactChromeLazyScrollGuardrailScanner.scanUiSources(sources)
        assertFalse("Expected cross-file LazyColumn inside ThemedDialog to fail", violations.isEmpty())
        assertTrue(
            "Expected violation to reference FolderDialog.kt and SharedFolderList.kt#SharedFolderList; got: $violations",
            violations.any {
                it.contains("FolderDialog.kt") &&
                    it.contains("SharedFolderList.kt#SharedFolderList") &&
                    it.contains("LazyColumn")
            },
        )
    }

    @Test
    fun scannerFlagsNestedVerticalScrollInScrollingThemedDialogDirectlyAndViaHelper() {
        val directNested =
            """
            @Composable
            fun NestedScrollDialog(onDismiss: () -> Unit) {
                ThemedDialog(
                    onDismissRequest = onDismiss,
                    title = "Gesture Editor",
                ) {
                    Column(modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                        Text("Content")
                    }
                }
            }
            """.trimIndent()

        val helperNested =
            """
            @Composable
            fun OuterNestedDialog(onDismiss: () -> Unit) {
                ThemedDialog(
                    onDismissRequest = onDismiss,
                    title = "Gesture Editor",
                ) {
                    InnerAssetList()
                }
            }

            @Composable
            private fun InnerAssetList() {
                Column(modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                    Text("Asset")
                }
            }
            """.trimIndent()

        assertFalse(
            "Expected direct nested verticalScroll inside scrolling ThemedDialog to fail",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("NestedScrollDialog.kt", directNested).isEmpty(),
        )
        assertFalse(
            "Expected helper nested verticalScroll inside scrolling ThemedDialog to fail",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("OuterNestedDialog.kt", helperNested).isEmpty(),
        )
    }

    @Test
    fun scannerAllowsVerticalScrollInsideNonScrollingThemedDialog() {
        val nonScrollingDialog =
            """
            @Composable
            fun ProfileLikeDialog(onDismiss: () -> Unit) {
                ThemedDialog(
                    onDismissRequest = onDismiss,
                    title = "Profile",
                    scrollableBody = false,
                ) {
                    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
                    Column(
                        modifier = if (unifiedScroll) {
                            Modifier.fillMaxWidth()
                        } else {
                            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                        },
                    ) {
                        Text("Profile body")
                    }
                }
            }
            """.trimIndent()

        assertTrue(
            "Expected verticalScroll inside ThemedDialog(scrollableBody = false) to pass",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("ProfileLikeDialog.kt", nonScrollingDialog).isEmpty(),
        )
    }

    @Test
    fun scannerFlagsUnguardedVerticalScrollInAdaptiveBottomSheetToolPanelAndDialog() {
        val badBottomSheet =
            """
            @Composable
            fun BadScrollSheet(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    title = "Alpha Mask",
                    scrollableBody = false,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text("Body")
                    }
                }
            }
            """.trimIndent()

        val badToolPanel =
            """
            @Composable
            fun BadScrollToolPanel() {
                ThemedToolPanel(title = "Wishlist") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text("Body")
                    }
                }
            }
            """.trimIndent()

        val badAdaptiveDialog =
            """
            @Composable
            fun BadScrollDialog(onDismiss: () -> Unit) {
                ThemedDialog(
                    onDismissRequest = onDismiss,
                    title = "Group Role",
                    scrollableBody = false,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text("Form")
                    }
                }
            }
            """.trimIndent()

        val badHelperSheet =
            """
            @Composable
            fun HostSheet(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    title = "Host",
                    scrollableBody = false,
                ) {
                    InnerScrollBody()
                }
            }

            @Composable
            private fun InnerScrollBody() {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text("Body")
                }
            }
            """.trimIndent()

        assertFalse(
            "Expected unguarded verticalScroll inside adaptive ThemedBottomSheet to fail",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("BadScrollSheet.kt", badBottomSheet).isEmpty(),
        )
        assertFalse(
            "Expected unguarded verticalScroll inside adaptive ThemedToolPanel to fail",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("BadScrollToolPanel.kt", badToolPanel).isEmpty(),
        )
        assertFalse(
            "Expected unguarded verticalScroll inside adaptive ThemedDialog(scrollableBody = false) to fail",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("BadScrollDialog.kt", badAdaptiveDialog).isEmpty(),
        )
        assertFalse(
            "Expected unguarded verticalScroll inside helper called by adaptive ThemedBottomSheet to fail",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("HostSheet.kt", badHelperSheet).isEmpty(),
        )
    }

    @Test
    fun scannerAcceptsCompactChromeAdaptiveVerticalScrollAndOptOutShells() {
        val adaptiveModifierShells =
            """
            @Composable
            fun GoodAdaptiveShells(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    title = "Sheet",
                    scrollableBody = false,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .compactChromeAdaptiveVerticalScroll(columnScope = this),
                    ) {
                        Text("Sheet body")
                    }
                }
                ThemedToolPanel(title = "Panel") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .compactChromeAdaptiveVerticalScroll(columnScope = this),
                    ) {
                        Text("Panel body")
                    }
                }
                ThemedDialog(
                    onDismissRequest = onDismiss,
                    title = "Dialog",
                    scrollableBody = false,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .compactChromeAdaptiveVerticalScroll(),
                    ) {
                        Text("Dialog body")
                    }
                }
            }
            """.trimIndent()

        val optOutAdaptive =
            """
            @Composable
            fun OptOutScrollDialog(onDismiss: () -> Unit) {
                ThemedDialog(
                    onDismissRequest = onDismiss,
                    title = "OptOut",
                    scrollableBody = false,
                    compactHeightScrollAdaptive = false,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text("Opt-out body")
                    }
                }
            }
            """.trimIndent()

        val boundedScroll =
            """
            @Composable
            fun BoundedScrollDialog(onDismiss: () -> Unit) {
                ThemedDialog(
                    onDismissRequest = onDismiss,
                    title = "Bounded",
                    scrollableBody = false,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text("Bounded body")
                    }
                }
            }
            """.trimIndent()

        assertTrue(
            "Expected compactChromeAdaptiveVerticalScroll to pass across all adaptive shells",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("GoodAdaptiveShells.kt", adaptiveModifierShells).isEmpty(),
        )
        assertTrue(
            "Expected compactHeightScrollAdaptive = false to allow raw verticalScroll",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("OptOutScrollDialog.kt", optOutAdaptive).isEmpty(),
        )
        assertTrue(
            "Expected heightIn-bounded verticalScroll inside non-scrolling adaptive dialog to pass",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("BoundedScrollDialog.kt", boundedScroll).isEmpty(),
        )
    }

    @Test
    fun scannerFlagsUnguardedVerticalScrollInTitleLessBottomSheetAndAllowsGuardedOrOptOutSheetsAndPanels() {
        val badTitleLessSheet =
            """
            @Composable
            fun BadTitleLessSheet(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    paneTitleText = "Alpha Body Map",
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text("Body map")
                    }
                }
            }
            """.trimIndent()

        val guardedTitleLessSheet =
            """
            @Composable
            fun GoodTitleLessSheet(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    paneTitleText = "Alpha Body Map",
                    scrollableBody = false,
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                ) {
                    val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                    Column(
                        modifier = if (isUnifiedScroll) {
                            Modifier.fillMaxWidth()
                        } else {
                            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                        },
                    ) {
                        Text("Body map")
                    }
                }
            }
            """.trimIndent()

        val guardedToolPanel =
            """
            @Composable
            fun GoodGuardedPanel() {
                ThemedToolPanel(title = "Destinations") {
                    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
                    Column(
                        modifier = if (!unifiedScroll) {
                            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                        } else {
                            Modifier.fillMaxWidth()
                        },
                    ) {
                        Text("Empty state")
                    }
                }
            }
            """.trimIndent()

        val optOutBottomSheetAndPanel =
            """
            @Composable
            fun OptOutSheetAndPanel(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    paneTitleText = "OptOut Sheet",
                    scrollableBody = false,
                    compactHeightScrollAdaptive = false,
                ) {
                    Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        Text("Sheet")
                    }
                }
                ThemedToolPanel(
                    title = "OptOut Panel",
                    compactHeightScrollAdaptive = false,
                ) {
                    Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        Text("Panel")
                    }
                }
            }
            """.trimIndent()

        assertFalse(
            "Expected unguarded verticalScroll inside title-less ThemedBottomSheet to fail",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("BadTitleLessSheet.kt", badTitleLessSheet).isEmpty(),
        )
        assertTrue(
            "Expected LocalCompactChromeUnifiedScroll-guarded verticalScroll inside title-less ThemedBottomSheet to pass",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("GoodTitleLessSheet.kt", guardedTitleLessSheet).isEmpty(),
        )
        assertTrue(
            "Expected LocalCompactChromeUnifiedScroll-guarded verticalScroll inside ThemedToolPanel to pass",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("GoodGuardedPanel.kt", guardedToolPanel).isEmpty(),
        )
        assertTrue(
            "Expected compactHeightScrollAdaptive = false on ThemedBottomSheet and ThemedToolPanel to pass",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("OptOutSheetAndPanel.kt", optOutBottomSheetAndPanel).isEmpty(),
        )
    }

    @Test
    fun scannerFlagsUnguardedScrollContainersAfterClosedIfOrElseBranch() {
        val afterClosedElse =
            """
            @Composable
            fun ClosedElseSheet(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    title = "Closed Else",
                    scrollableBody = false,
                ) {
                    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
                    if (unifiedScroll) {
                        Column { Text("Unified") }
                    } else {
                        LazyColumn(modifier = Modifier.weight(1f)) {
                            item { Text("Guarded") }
                        }
                    }
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        item { Text("Unguarded after closed else") }
                    }
                }
            }
            """.trimIndent()

        val afterClosedNegatedIf =
            """
            @Composable
            fun ClosedNegatedIfSheet(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    title = "Closed Negated If",
                    scrollableBody = false,
                ) {
                    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
                    if (!unifiedScroll) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            Text("Guarded")
                        }
                    }
                    Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        Text("Unguarded after closed if")
                    }
                }
            }
            """.trimIndent()

        val elseViolations = CompactChromeLazyScrollGuardrailScanner.scanUiSource("ClosedElseSheet.kt", afterClosedElse)
        assertFalse(
            "Expected LazyColumn after closed else block to fail; got: $elseViolations",
            elseViolations.isEmpty(),
        )

        val ifViolations = CompactChromeLazyScrollGuardrailScanner.scanUiSource("ClosedNegatedIfSheet.kt", afterClosedNegatedIf)
        assertFalse(
            "Expected verticalScroll after closed if (!unifiedScroll) block to fail; got: $ifViolations",
            ifViolations.isEmpty(),
        )
    }

    @Test
    fun scannerFlagsUnguardedLazyColumnInUnrelatedElseOrNegatedIfAfterUnifiedScrollRead() {
        val unrelatedElseBranch =
            """
            @Composable
            fun ConferencePickerLikeSheet(suggestions: List<String>, onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    title = "Conference",
                    scrollableBody = false,
                ) {
                    val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                    if (isUnifiedScroll) {
                        Column { Text("Header") }
                    }
                    if (suggestions.isEmpty()) {
                        Text("No suggestions")
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxWidth()) {
                            item { Text("Unguarded row") }
                        }
                    }
                }
            }
            """.trimIndent()

        val unrelatedNegatedIf =
            """
            @Composable
            fun UnrelatedNegatedIfSheet(suggestions: List<String>, onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    title = "Conference",
                    scrollableBody = false,
                ) {
                    val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                    if (!suggestions.isEmpty()) {
                        LazyColumn(modifier = Modifier.fillMaxWidth()) {
                            item { Text("Unguarded row") }
                        }
                    }
                }
            }
            """.trimIndent()

        val legitimateUnifiedElse =
            """
            @Composable
            fun LegitimateUnifiedElseSheet(suggestions: List<String>, onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    title = "Conference",
                    scrollableBody = false,
                ) {
                    val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                    if (isUnifiedScroll) {
                        Column { Text("Unified list") }
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxWidth()) {
                            item { Text("Guarded row") }
                        }
                    }
                }
            }
            """.trimIndent()

        val elseViolations = CompactChromeLazyScrollGuardrailScanner.scanUiSource("ConferencePickerLikeSheet.kt", unrelatedElseBranch)
        assertFalse(
            "Expected unguarded LazyColumn inside unrelated else branch to fail; got: $elseViolations",
            elseViolations.isEmpty(),
        )

        val negatedIfViolations = CompactChromeLazyScrollGuardrailScanner.scanUiSource("UnrelatedNegatedIfSheet.kt", unrelatedNegatedIf)
        assertFalse(
            "Expected unguarded LazyColumn inside unrelated negated if branch to fail; got: $negatedIfViolations",
            negatedIfViolations.isEmpty(),
        )

        val legitimateViolations = CompactChromeLazyScrollGuardrailScanner.scanUiSource("LegitimateUnifiedElseSheet.kt", legitimateUnifiedElse)
        assertTrue(
            "Expected legitimate if (isUnifiedScroll) ... else { LazyColumn } branch to pass; got: $legitimateViolations",
            legitimateViolations.isEmpty(),
        )
    }

    @Test
    fun scannerFlagsUnguardedSheetStateWithCanDismissAndAcceptsGuardedVariants() {
        val unguardedLocalVar =
            """
            @Composable
            fun BadGuardedSheet(isSubmitting: Boolean, onDismiss: () -> Unit) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    sheetState = sheetState,
                    title = "Submitting",
                    canDismiss = !isSubmitting,
                ) {
                    Text("Body")
                }
            }
            """.trimIndent()

        val unguardedInline =
            """
            @Composable
            fun BadInlineSheet(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    paneTitleText = "Locked",
                    canDismiss = false,
                    compactHeightScrollAdaptive = false,
                ) {
                    Text("Body")
                }
            }
            """.trimIndent()

        val guardedHelper =
            """
            @Composable
            fun GoodHelperSheet(isSubmitting: Boolean, onDismiss: () -> Unit) {
                val sheetState = rememberGuardedThemedBottomSheetState(canDismiss = !isSubmitting)
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    sheetState = sheetState,
                    title = "Submitting",
                    canDismiss = !isSubmitting,
                ) {
                    Text("Body")
                }
            }
            """.trimIndent()

        val manualConfirmGuard =
            """
            @Composable
            fun GoodManualSheet(isSubmitting: Boolean, onDismiss: () -> Unit) {
                val sheetState = rememberModalBottomSheetState(
                    skipPartiallyExpanded = true,
                    confirmValueChange = { target -> !(target == SheetValue.Hidden && isSubmitting) },
                )
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    sheetState = sheetState,
                    title = "Submitting",
                    canDismiss = !isSubmitting,
                ) {
                    Text("Body")
                }
            }
            """.trimIndent()

        val omittedSheetState =
            """
            @Composable
            fun GoodDefaultSheet(isSubmitting: Boolean, onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    title = "Submitting",
                    canDismiss = !isSubmitting,
                ) {
                    Text("Body")
                }
            }
            """.trimIndent()

        val localViolations = CompactChromeLazyScrollGuardrailScanner.scanUiSource("BadGuardedSheet.kt", unguardedLocalVar)
        assertFalse(
            "Expected unguarded local sheetState with canDismiss to fail",
            localViolations.isEmpty(),
        )

        val inlineViolations = CompactChromeLazyScrollGuardrailScanner.scanUiSource("BadInlineSheet.kt", unguardedInline)
        assertFalse(
            "Expected unguarded inline rememberModalBottomSheetState with canDismiss to fail",
            inlineViolations.isEmpty(),
        )

        assertTrue(
            "Expected rememberGuardedThemedBottomSheetState to pass",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("GoodHelperSheet.kt", guardedHelper).isEmpty(),
        )
        assertTrue(
            "Expected manual confirmValueChange guard to pass",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("GoodManualSheet.kt", manualConfirmGuard).isEmpty(),
        )
        assertTrue(
            "Expected omitted sheetState to pass",
            CompactChromeLazyScrollGuardrailScanner.scanUiSource("GoodDefaultSheet.kt", omittedSheetState).isEmpty(),
        )
    }

    @Test
    fun scannerFlagsNestedVerticalScrollAndUnguardedLazyColumnInScrollingThemedBottomSheet() {
        val scrollingTitlelessNestedScroll =
            """
            @Composable
            fun ScrollingTitlelessNestedScroll(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    paneTitleText = "Map Share",
                    compactHeightScrollAdaptive = false,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text("Copy SLURL")
                    }
                }
            }
            """.trimIndent()

        val scrollingTitledNestedScrollViaHelper =
            """
            @Composable
            fun ScrollingTitledSheet(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    title = "Share",
                ) {
                    InnerVerticalScrollBody()
                }
            }

            @Composable
            private fun InnerVerticalScrollBody() {
                Column(modifier = Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                    Text("Action")
                }
            }
            """.trimIndent()

        val scrollingSheetUnguardedLazyWhenAdaptiveDisabled =
            """
            @Composable
            fun ScrollingLazySheet(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    paneTitleText = "Recent Items",
                    compactHeightScrollAdaptive = false,
                ) {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        item { Text("Row") }
                    }
                }
            }
            """.trimIndent()

        val scrollingSheetUnifiedBranchLazy =
            """
            @Composable
            fun ScrollingUnifiedBranchLazySheet(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    paneTitleText = "Picker",
                ) {
                    val unified = LocalCompactChromeUnifiedScroll.current
                    if (unified) {
                        Column { Text("Row") }
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxWidth()) {
                            item { Text("Row") }
                        }
                    }
                }
            }
            """.trimIndent()

        val scrollingSheetBoundedLazy =
            """
            @Composable
            fun ScrollingBoundedLazySheet(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    paneTitleText = "Bounded Picker",
                ) {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
                        item { Text("Row") }
                    }
                }
            }
            """.trimIndent()

        val titlelessNestedViolations = CompactChromeLazyScrollGuardrailScanner.scanUiSource(
            "ScrollingTitlelessNestedScroll.kt",
            scrollingTitlelessNestedScroll,
        )
        assertFalse(
            "Expected nested verticalScroll inside scrolling titleless ThemedBottomSheet to fail",
            titlelessNestedViolations.isEmpty(),
        )
        assertTrue(
            "Expected violation message to recommend scrollableBody = false; got: $titlelessNestedViolations",
            titlelessNestedViolations.any { it.contains("scrollableBody = false") },
        )

        val titledHelperViolations = CompactChromeLazyScrollGuardrailScanner.scanUiSource(
            "ScrollingTitledSheet.kt",
            scrollingTitledNestedScrollViaHelper,
        )
        assertFalse(
            "Expected helper nested verticalScroll inside scrolling titled ThemedBottomSheet to fail",
            titledHelperViolations.isEmpty(),
        )

        val lazyWhenAdaptiveDisabledViolations = CompactChromeLazyScrollGuardrailScanner.scanUiSource(
            "ScrollingLazySheet.kt",
            scrollingSheetUnguardedLazyWhenAdaptiveDisabled,
        )
        assertFalse(
            "Expected unguarded LazyColumn inside scrolling ThemedBottomSheet (even with compactHeightScrollAdaptive = false) to fail",
            lazyWhenAdaptiveDisabledViolations.isEmpty(),
        )

        val unifiedBranchLazyViolations = CompactChromeLazyScrollGuardrailScanner.scanUiSource(
            "ScrollingUnifiedBranchLazySheet.kt",
            scrollingSheetUnifiedBranchLazy,
        )
        assertFalse(
            "Expected LazyColumn guarded only by LocalCompactChromeUnifiedScroll inside scrolling ThemedBottomSheet to fail",
            unifiedBranchLazyViolations.isEmpty(),
        )

        val boundedLazyViolations = CompactChromeLazyScrollGuardrailScanner.scanUiSource(
            "ScrollingBoundedLazySheet.kt",
            scrollingSheetBoundedLazy,
        )
        assertTrue(
            "Expected heightIn-bounded LazyColumn inside scrolling ThemedBottomSheet to pass; got: $boundedLazyViolations",
            boundedLazyViolations.isEmpty(),
        )
    }
}
