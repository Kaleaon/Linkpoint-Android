package app.linkpoint.core

import java.io.File

/**
 * Static scanner discovering modal overlays across all `.kt` files under
 * `app/src/main/kotlin/app/linkpoint/viewer/ui/` (and multi-overlay `*Sheets.kt` / `*Dialogs.kt` /
 * `*Modals.kt` / `*Drawers.kt` / `*Overlays.kt` files when configured).
 *
 * Detects every top-level `@Composable` function inside a scanned file that either:
 * 1. Has a name ending in `Sheet`, `Dialog`, `Modal`, or `Drawer`, or
 * 2. Invokes `ThemedBottomSheet`, `ThemedDialog`, `ModalBottomSheet`,
 *    `ThemedCommerceConfirmationDialog`, `ConfirmDestructiveDialog`, `ThemedAlertDialog`,
 *    `AlertDialog`, `ThemedModalDialog`, `Dialog`, or `BasicAlertDialog` in its body.
 *
 * Uses [KotlinSourceMasking] so comments and string literals cannot cause false positives.
 */
object EmbeddedOverlayScanner {

    val DEFAULT_EMBEDDED_FILE_SUFFIXES: Set<String> = setOf(".kt")
    val MULTI_OVERLAY_FILE_SUFFIXES: Set<String> = setOf(
        "Sheets.kt",
        "Dialogs.kt",
        "Modals.kt",
        "Drawers.kt",
        "Overlays.kt",
    )
    val SINGULAR_OVERLAY_FILE_SUFFIXES: Set<String> = setOf(
        "Sheet.kt",
        "Dialog.kt",
        "Modal.kt",
        "Drawer.kt",
        "Overlay.kt",
    )

    data class DiscoveredEmbeddedOverlay(
        val relativeFilePath: String,
        val composableSymbol: String,
        val matchReasons: Set<String>,
    ) {
        val key: String
            get() = "$relativeFilePath#$composableSymbol"
    }

    private val OVERLAY_SYMBOL_SUFFIX_REGEX = Regex("""^.*(Sheet|Dialog|Modal|Drawer)$""")
    private val TOP_LEVEL_FUN_REGEX = Regex(
        """^(?:(?:private|internal|public|inline)\s+)*fun\s+(?:<[^>]+>\s+)?(?:[A-Za-z0-9_<>, ?.*]+\.)?([A-Za-z0-9_]+)\s*\(""",
    )
    private val MODAL_SHELL_INVOCATION_REGEX = Regex(
        """(?<![A-Za-z0-9_])(ThemedBottomSheet|ThemedDialog|ModalBottomSheet|ThemedCommerceConfirmationDialog|ConfirmDestructiveDialog|ThemedAlertDialog|AlertDialog|ThemedModalDialog|Dialog|BasicAlertDialog)\s*\(""",
    )
    private val COMPOSABLE_ANNOTATION_REGEX = Regex("""(?<![A-Za-z0-9_])@Composable(?![A-Za-z0-9_])""")

    fun scanDirectory(
        uiRoot: File,
        fileSuffixes: Set<String> = DEFAULT_EMBEDDED_FILE_SUFFIXES,
    ): List<DiscoveredEmbeddedOverlay> = scanDirectories(
        uiRoots = listOf(uiRoot),
        fileSuffixes = fileSuffixes,
    )

    fun scanDirectories(
        uiRoots: List<File>,
        fileSuffixes: Set<String> = DEFAULT_EMBEDDED_FILE_SUFFIXES,
    ): List<DiscoveredEmbeddedOverlay> {
        val discovered = mutableListOf<DiscoveredEmbeddedOverlay>()
        val seenCanonicalPaths = HashSet<String>()
        for (uiRoot in uiRoots) {
            if (!uiRoot.isDirectory) continue
            uiRoot.walkTopDown()
                .filter { file -> file.isFile && fileSuffixes.any { suffix -> file.name.endsWith(suffix) } }
                .sortedBy { file -> file.relativeTo(uiRoot).invariantSeparatorsPath }
                .forEach { file ->
                    if (seenCanonicalPaths.add(file.canonicalPath)) {
                        val relativePath = file.relativeTo(uiRoot).invariantSeparatorsPath
                        discovered += scanSource(relativePath, file.readText(Charsets.UTF_8))
                    }
                }
        }
        return discovered
    }

    fun scanSource(
        relativeFilePath: String,
        source: String,
    ): List<DiscoveredEmbeddedOverlay> {
        val masked = KotlinSourceMasking.maskCommentsAndStrings(source)
        val lines = masked.lines()

        var pendingComposable = false
        var currentTopLevelFun: String? = null
        var currentFunIsComposable = false
        val reasonsBySymbol = linkedMapOf<String, LinkedHashSet<String>>()

        for (line in lines) {
            val trimmed = line.trim()
            val startsAtColumnZero = line.isNotEmpty() && !line[0].isWhitespace()

            if (startsAtColumnZero && COMPOSABLE_ANNOTATION_REGEX.containsMatchIn(line)) {
                pendingComposable = true
            }

            val topLevelMatch = TOP_LEVEL_FUN_REGEX.find(line)
            if (topLevelMatch != null) {
                val funName = topLevelMatch.groupValues[1]
                currentTopLevelFun = funName
                currentFunIsComposable = pendingComposable
                pendingComposable = false

                if (currentFunIsComposable && OVERLAY_SYMBOL_SUFFIX_REGEX.matches(funName)) {
                    reasonsBySymbol.getOrPut(funName) { linkedSetOf() }.add("declaration_suffix")
                }
            } else if (startsAtColumnZero && !trimmed.startsWith("@")) {
                pendingComposable = false
                if (isNewTopLevelDeclaration(trimmed)) {
                    currentTopLevelFun = null
                    currentFunIsComposable = false
                }
            }

            if (currentTopLevelFun != null && currentFunIsComposable) {
                for (match in MODAL_SHELL_INVOCATION_REGEX.findAll(line)) {
                    val shellName = match.groupValues[1]
                    reasonsBySymbol.getOrPut(currentTopLevelFun) { linkedSetOf() }.add(shellName)
                }
            }
        }

        return reasonsBySymbol.entries.map { (symbol, reasons) ->
            DiscoveredEmbeddedOverlay(
                relativeFilePath = relativeFilePath,
                composableSymbol = symbol,
                matchReasons = reasons.toSet(),
            )
        }
    }

    private fun isNewTopLevelDeclaration(trimmedLine: String): Boolean {
        val prefixes = listOf(
            "class ",
            "data class ",
            "sealed class ",
            "sealed interface ",
            "interface ",
            "enum class ",
            "object ",
            "private class ",
            "internal class ",
            "private data class ",
            "internal data class ",
            "private enum class ",
            "internal enum class ",
            "private object ",
            "internal object ",
            "val ",
            "var ",
            "private val ",
            "internal val ",
            "const val ",
            "private const val ",
            "internal const val ",
        )
        return prefixes.any { trimmedLine.startsWith(it) }
    }
}
