package app.linkpoint.viewer.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsModifier
import androidx.compose.ui.semantics.SemanticsProperties
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.linkpointHeading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Semantics and source-contract tests for [Modifier.linkpointHeading],
 * [app.linkpoint.viewer.ui.components.ThemedAlertDialog], and programmatic TalkBack heading
 * semantics across system sheets and core screens (WCAG 2.2 SC 1.3.1, SC 2.4.6, SC 2.4.10).
 */
class HeadingSemanticsContractTest {

    private fun resolveViewerRoot(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer"),
            File("app/src/main/kotlin/app/linkpoint/viewer"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate viewer source root from ${File(".").absolutePath}")
    }

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        if (file.name == "GestureEditorDialog.kt") {
            return KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        }
        val files = when (file.name) {
            "MapScreen.kt" -> listOf(
                file,
                File(file.parentFile, "MapInspectorUi.kt"),
                File(file.parentFile, "MapInspectorTeleportHeader.kt"),
            )

            "ChatScreen.kt", "PlacesDrawer.kt" -> return loadPackage("app", "app.linkpoint.viewer.ui")

            else -> listOf(file)
        }
        return files.joinToString("\n") { it.readText() }
    }

    @Test
    fun linkpointHeadingSetsHeadingPropertyWithoutClearingDescendants() {
        val modifier = Modifier.linkpointHeading() as SemanticsModifier
        val config = modifier.semanticsConfiguration
        assertTrue(
            "Modifier.linkpointHeading() must set SemanticsProperties.Heading",
            SemanticsProperties.Heading in config,
        )
        assertFalse(
            "Modifier.linkpointHeading() must not clear descendant semantics",
            config.isClearingSemantics,
        )
        assertFalse(
            "Modifier.linkpointHeading() must not merge descendants by default",
            config.isMergingSemanticsOfDescendants,
        )

        val mergedModifier = Modifier.linkpointHeading(mergeDescendants = true) as SemanticsModifier
        val mergedConfig = mergedModifier.semanticsConfiguration
        assertTrue(
            "Modifier.linkpointHeading(mergeDescendants = true) must set SemanticsProperties.Heading",
            SemanticsProperties.Heading in mergedConfig,
        )
        assertFalse(
            "Modifier.linkpointHeading(mergeDescendants = true) must not clear descendant semantics",
            mergedConfig.isClearingSemantics,
        )
        assertTrue(
            "Modifier.linkpointHeading(mergeDescendants = true) must merge descendants when requested",
            mergedConfig.isMergingSemanticsOfDescendants,
        )

        val builtConfig = SemanticsConfiguration().apply(
            AccessibleControlsDefaults.buildHeadingSemantics(),
        )
        assertTrue(
            "AccessibleControlsDefaults.buildHeadingSemantics() must set SemanticsProperties.Heading",
            SemanticsProperties.Heading in builtConfig,
        )
    }

    @Test
    fun themedAccordionSectionAttachesLinkpointHeading() {
        val uiComponents = loadPackage("viewer-ui-components", "app.linkpoint.viewer.ui.components")
        val accordionFn = uiComponents
            .substringAfter("fun ThemedAccordionSection(")
            .substringBefore("\n/**")
        assertTrue(
            "ThemedAccordionSection must exist in viewer-ui-components",
            uiComponents.contains("fun ThemedAccordionSection("),
        )
        assertTrue(
            "ThemedAccordionSection must expose isHeading: Boolean = true parameter",
            accordionFn.contains("isHeading: Boolean = true"),
        )
        assertTrue(
            "ThemedAccordionSection must attach linkpointHeading() to its expandable header",
            accordionFn.contains(".linkpointHeading()"),
        )
    }

    @Test
    fun themedAlertDialogWrapsTitleWithHeadingSemanticsAndEnforcesMinTouchTarget() {
        val themedComponents = loadPackage("app", "app.linkpoint.viewer.ui.components")
        val dialogFn = themedComponents
            .substringAfter("fun ThemedAlertDialog(")
            .substringBefore("\n/**")
        assertTrue(
            "ThemedAlertDialog must exist in app.linkpoint.viewer.ui.components",
            themedComponents.contains("fun ThemedAlertDialog("),
        )
        assertTrue(
            "ThemedAlertDialog must wrap its title slot with Modifier.semantics { heading() }",
            dialogFn.contains("Modifier.semantics { heading() }"),
        )
        assertTrue(
            "ThemedAlertDialog must enforce 48dp minimum action heights",
            dialogFn.contains("defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)"),
        )
        assertTrue(
            "ThemedAlertDialog must delegate to ThemedDialog rather than raw Material 3 AlertDialog",
            dialogFn.contains("ThemedDialog(") &&
                !Regex("""(?<!Themed)\bAlertDialog\s*\(""").containsMatchIn(dialogFn),
        )

        val confirmDestructive = readAppSource(
            "src/main/kotlin/app/linkpoint/viewer/ui/components/ConfirmDestructiveDialog.kt",
        )
        assertTrue(
            "ConfirmDestructiveDialog must delegate to ThemedDialog or ThemedAlertDialog",
            confirmDestructive.contains("ThemedDialog(") || confirmDestructive.contains("ThemedAlertDialog("),
        )
        assertFalse(
            "ConfirmDestructiveDialog must not invoke raw AlertDialog(",
            Regex("""(?<!Themed)\bAlertDialog\s*\(""").containsMatchIn(confirmDestructive),
        )
    }

    @Test
    fun zeroRawAlertDialogCallsAnywhereInViewer() {
        val viewerRoot = resolveViewerRoot()
        val ktFiles = viewerRoot
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.relativeTo(viewerRoot).path }
            .toList()

        val rawDialogRegex = Regex("""(?<!Themed)\b(?:androidx\.compose\.material3\.)?(?:AlertDialog|DatePickerDialog)\s*\(""")
        val violations = mutableListOf<String>()

        for (file in ktFiles) {
            val relPath = file.relativeTo(viewerRoot).path.replace('\\', '/')

            file.readLines().forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                if (rawDialogRegex.containsMatchIn(line)) {
                    violations += "$relPath:${idx + 1}: $trimmed"
                }
            }
        }

        assertEquals(
            "Expected 0 raw Material 3 AlertDialog( or DatePickerDialog( calls anywhere in app/src/main/kotlin/app/linkpoint/viewer/ " +
                "(use ThemedDialog, ThemedAlertDialog, or ConfirmDestructiveDialog instead):\n" +
                violations.joinToString("\n"),
            emptyList<String>(),
            violations,
        )
    }

    @Test
    fun zeroPlainTextTitleSlotThemedAlertDialogCallsInProduction() {
        val sampleWithViolations = """
            ThemedAlertDialog(
                onDismissRequest = {},
                title = { Text("Plain Single Line") },
                confirmButton = {},
            )
            ThemedAlertDialog(
                onDismissRequest = {},
                title = {
                    Text(
                        text = stringResource(R.string.example),
                    )
                },
                confirmButton = {},
            )
            ThemedAlertDialog(
                onDismissRequest = {},
                title = "Formatted String Title",
                confirmButton = {},
            )
            ThemedAlertDialog(
                onDismissRequest = {},
                title = {
                    Row { Text("Custom Composite Header") }
                },
                confirmButton = {},
            )
        """.trimIndent()
        assertEquals(
            "Scanner must detect single-line and multi-line plain-text title slots without false positives",
            listOf(3, 8),
            findPlainTextTitleSlotThemedAlertDialogLines(sampleWithViolations),
        )

        val repoRoot = listOf(File("."), File(".."))
            .firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("Could not locate repository root containing settings.gradle.kts from ${File(".").absolutePath}")

        val productionMainDirs = repoRoot.listFiles()
            .orEmpty()
            .filter { it.isDirectory && !it.name.startsWith(".") && it.name != "build" }
            .map { File(it, "src/main/kotlin") }
            .filter { it.isDirectory }
            .sortedBy { it.path }

        assertTrue(
            "Expected production src/main/kotlin directories under ${repoRoot.absolutePath}",
            productionMainDirs.isNotEmpty(),
        )

        val violations = mutableListOf<String>()
        for (mainDir in productionMainDirs) {
            mainDir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .sortedBy { it.relativeTo(repoRoot).path }
                .forEach { file ->
                    val source = file.readText()
                    if (!source.contains("ThemedAlertDialog(")) return@forEach
                    val relPath = file.relativeTo(repoRoot).path.replace('\\', '/')
                    for (lineNumber in findPlainTextTitleSlotThemedAlertDialogLines(source)) {
                        violations += "$relPath:$lineNumber"
                    }
                }
        }

        assertEquals(
            "Expected 0 production ThemedAlertDialog calls passing title = { Text(...) } " +
                "(use ThemedAlertDialog(title = ...) so PanelChromeStyle.formatTitle and TalkBack contentDescription apply):\n" +
                violations.joinToString("\n"),
            emptyList<String>(),
            violations,
        )
    }

    private fun findPlainTextTitleSlotThemedAlertDialogLines(source: String): List<Int> {
        val violations = mutableListOf<Int>()
        val target = "ThemedAlertDialog"
        var i = 0
        while (i < source.length) {
            val next = skipNonCode(source, i)
            if (next != i) {
                i = next
                continue
            }
            if (source.startsWith(target, i) &&
                (i == 0 || !isIdentChar(source[i - 1])) &&
                (i + target.length >= source.length || !isIdentChar(source[i + target.length]))
            ) {
                val before = source.substring(0, i).trimEnd()
                val isDeclaration = before.endsWith("fun") &&
                    (before.length == 3 || !isIdentChar(before[before.length - 4]))
                var j = i + target.length
                while (j < source.length && source[j].isWhitespace()) j++
                if (!isDeclaration && j < source.length && source[j] == '(') {
                    val closeParen = findMatchingDelimiter(source, j, '(', ')')
                    if (closeParen > j) {
                        findPlainTextTitleParamOffset(source, j + 1, closeParen)?.let { offset ->
                            violations += lineNumberAt(source, offset)
                        }
                        i = j + 1
                        continue
                    }
                }
            }
            i++
        }
        return violations
    }

    private fun findPlainTextTitleParamOffset(source: String, start: Int, end: Int): Int? {
        var i = start
        var parenDepth = 0
        var braceDepth = 0
        while (i < end) {
            val next = skipNonCode(source, i)
            if (next != i) {
                i = next
                continue
            }
            when (source[i]) {
                '(' -> parenDepth++
                ')' -> if (parenDepth > 0) parenDepth--
                '{' -> braceDepth++
                '}' -> if (braceDepth > 0) braceDepth--
            }
            if (parenDepth == 0 && braceDepth == 0 &&
                source.startsWith("title", i) &&
                (i == start || !isIdentChar(source[i - 1])) &&
                (i + 5 >= end || !isIdentChar(source[i + 5]))
            ) {
                var j = i + 5
                while (j < end && source[j].isWhitespace()) j++
                if (j < end && source[j] == '=') {
                    j++
                    while (j < end && source[j].isWhitespace()) j++
                    if (j < end && source[j] == '{') {
                        val closeBrace = findMatchingDelimiter(source, j, '{', '}')
                        if (closeBrace in (j + 1) until end) {
                            val body = source.substring(j + 1, closeBrace).trim()
                            if (isSingleTextCall(body)) {
                                return i
                            }
                        }
                    }
                }
            }
            i++
        }
        return null
    }

    private fun isSingleTextCall(body: String): Boolean {
        val prefixes = listOf("Text", "androidx.compose.material3.Text")
        for (prefix in prefixes) {
            if (!body.startsWith(prefix)) continue
            var j = prefix.length
            while (j < body.length && body[j].isWhitespace()) j++
            if (j < body.length && body[j] == '(') {
                val closeParen = findMatchingDelimiter(body, j, '(', ')')
                if (closeParen == body.lastIndex) {
                    return true
                }
            }
        }
        return false
    }

    private fun findMatchingDelimiter(source: String, openIndex: Int, openChar: Char, closeChar: Char): Int {
        var depth = 0
        var i = openIndex
        while (i < source.length) {
            val next = skipNonCode(source, i)
            if (next != i) {
                i = next
                continue
            }
            when (source[i]) {
                openChar -> depth++

                closeChar -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
    }

    private fun skipNonCode(source: String, index: Int): Int {
        if (index + 1 < source.length && source[index] == '/' && source[index + 1] == '/') {
            val nl = source.indexOf('\n', index + 2)
            return if (nl == -1) source.length else nl + 1
        }
        if (index + 1 < source.length && source[index] == '/' && source[index + 1] == '*') {
            val end = source.indexOf("*/", index + 2)
            return if (end == -1) source.length else end + 2
        }
        if (source.startsWith("\"\"\"", index)) {
            val end = source.indexOf("\"\"\"", index + 3)
            return if (end == -1) source.length else end + 3
        }
        if (source[index] == '"') {
            var i = index + 1
            while (i < source.length) {
                if (source[i] == '\\') {
                    i += 2
                } else if (source[i] == '"') {
                    return i + 1
                } else {
                    i++
                }
            }
            return source.length
        }
        if (source[index] == '\'') {
            var i = index + 1
            while (i < source.length) {
                if (source[i] == '\\') {
                    i += 2
                } else if (source[i] == '\'') {
                    return i + 1
                } else {
                    i++
                }
            }
            return source.length
        }
        return index
    }

    private fun isIdentChar(ch: Char): Boolean = ch.isLetterOrDigit() || ch == '_'

    private fun lineNumberAt(source: String, offset: Int): Int {
        var line = 1
        for (idx in 0 until offset.coerceAtMost(source.length)) {
            if (source[idx] == '\n') line++
        }
        return line
    }

    @Test
    fun systemSheetsAndCoreScreensExposeProgrammaticHeadings() {
        val systemDialogSource = loadPackage("app", "app.linkpoint.viewer.ui")
        val containerFn = systemDialogSource
            .substringAfter("internal fun SystemDialogSheetContainer(")
            .substringBefore("internal fun SystemDialogMetadataBox(")
        assertTrue(
            "SystemDialogSheetContainer must delegate its categoryLabel heading to ThemedToolPanel",
            containerFn.contains("ThemedToolPanel(") &&
                containerFn.contains("title = categoryLabel"),
        )
        val regionRestartFn = systemDialogSource
            .substringAfter("private fun RegionRestartSheetContent(")
            .substringBefore("private fun SimulatorAlertSheetContent(")
        assertTrue(
            "RegionRestartSheetContent must attach linkpointHeading() to its headline",
            regionRestartFn.contains(".linkpointHeading()"),
        )

        val rootSource = loadPackage("app", "app.linkpoint.viewer.ui")
        val accountHubSection = rootSource
            .substringAfter("if (showAccountHub)")
            .substringBefore("// Presence Quick-Switch Strip")
        assertTrue(
            "Root.kt Account Hub sheet must attach linkpointHeading() to residentName header",
            accountHubSection.contains("text = residentName") &&
                accountHubSection.contains(".linkpointHeading()"),
        )

        assertScreenExposesProgrammaticHeadings(
            screenFile = "LoginHeaderAndBanners.kt",
            minHeadings = 2,
            description = "attach linkpointHeading() to brandHeader and auto-reconnect title",
        )
        val loginStartupOverlaySource = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/LoginStartupOverlay.kt")
        assertTrue(
            "LoginStartupOverlay.kt must delegate its overlayTitle heading to ThemedScreenHeader",
            loginStartupOverlaySource.contains("ThemedScreenHeader(") &&
                loginStartupOverlaySource.contains("title = overlayTitle"),
        )
        assertScreenExposesProgrammaticHeadings(
            screenFile = "ChatScreen.kt",
            minHeadings = 2,
            description = "attach linkpointHeading() to IM and group thread headers",
        )
        assertScreenExposesProgrammaticHeadings(
            screenFile = "NotificationCenterUi.kt",
            minHeadings = 1,
            description = "attach linkpointHeading() to drawer header",
        )
        assertScreenExposesProgrammaticHeadings(
            screenFile = "NotificationCautionModals.kt",
            minHeadings = 1,
            description = "attach linkpointHeading() to security card title",
        )
        assertScreenExposesProgrammaticHeadings(
            screenFile = "ObjectBuySheet.kt",
            description = "attach linkpointHeading() to its header title",
        )
        assertScreenExposesProgrammaticHeadings(
            screenFile = "InventoryAssetPickerSheet.kt",
            description = "attach linkpointHeading() to its header title",
        )

        // Multi-section workflows using ThemedSectionTitle or Modifier.linkpointHeading()
        assertScreenExposesProgrammaticHeadings(
            screenFile = "MapScreen.kt",
            minHeadings = 2,
            allowThemedSectionTitle = true,
            description = "expose programmatic headings on compact and expanded map inspector headers",
        )
        assertScreenExposesProgrammaticHeadings(
            screenFile = "PlacesDrawer.kt",
            minHeadings = 2,
            allowThemedSectionTitle = true,
            description = "expose programmatic headings on history date buckets and destination guide empty state",
        )
        assertScreenExposesProgrammaticHeadings(
            screenFile = "LslScriptEditorDialog.kt",
            minHeadings = 2,
            allowThemedSectionTitle = true,
            description = "expose programmatic headings on read-only and load-error state headers",
        )
        assertScreenExposesProgrammaticHeadings(
            screenFile = "GestureEditorDialog.kt",
            minHeadings = 2,
            allowThemedSectionTitle = true,
            description = "expose programmatic headings on gesture steps and local preview headers",
        )
        assertScreenExposesProgrammaticHeadings(
            screenFile = "OfflineGridScreen.kt",
            minHeadings = 2,
            allowThemedSectionTitle = true,
            description = "expose programmatic headings on cached grids and password-reset card headers",
        )
        assertScreenExposesProgrammaticHeadings(
            screenFile = "BuyLandModal.kt",
            allowThemedSectionTitle = true,
            description = "expose programmatic heading on Estate Covenant section header",
        )
        assertScreenExposesProgrammaticHeadings(
            screenFile = "SellLandModal.kt",
            allowThemedSectionTitle = true,
            description = "expose programmatic heading on Authorized Buyer section header",
        )
    }

    private fun assertScreenExposesProgrammaticHeadings(
        screenFile: String,
        minHeadings: Int = 1,
        allowThemedSectionTitle: Boolean = false,
        description: String,
    ) {
        val source = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/$screenFile")
        val pattern = if (allowThemedSectionTitle) {
            Regex("""(?:ThemedSectionTitle|\.linkpointHeading)\s*\(""")
        } else {
            Regex("""\.linkpointHeading\(\)""")
        }
        val count = pattern.findAll(source).count()
        assertTrue(
            "$screenFile must $description (found $count, expected >= $minHeadings)",
            count >= minHeadings,
        )
    }
}
