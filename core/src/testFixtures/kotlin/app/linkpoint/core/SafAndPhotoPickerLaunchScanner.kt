package app.linkpoint.core

import java.io.File

/**
 * Static scanner preventing `:app` production code from introducing unguarded `.launch(...)` calls
 * on Storage Access Framework (SAF), `GetContent`, or Photo Picker `ActivityResultLauncher`
 * instances.
 *
 * Devices without a system document or photo picker (such as XR headsets, minimal AOSP builds, and
 * restricted work profiles) throw [android.content.ActivityNotFoundException] from raw `.launch()`.
 * All such launches must go through `safeLaunch(...)` in
 * `app.linkpoint.viewer.ui.ActivityResultLauncherExt.kt`.
 */
object SafAndPhotoPickerLaunchScanner {

    data class Violation(
        val filePath: String,
        val lineNumber: Int,
        val launcherName: String,
        val line: String,
    ) {
        override fun toString(): String = "$filePath:$lineNumber: unguarded .launch(...) on SAF/Photo Picker launcher '$launcherName'. " +
            "Use safeLaunch(...) from ActivityResultLauncherExt.kt -> ${line.trim()}"
    }

    data class ModalHostStateViolation(
        val filePath: String,
        val lineNumber: Int,
        val stateName: String,
        val modalName: String,
        val line: String,
    ) {
        override fun toString(): String = "$filePath:$lineNumber: volatile remember state '$stateName' hosts SAF/Photo Picker modal '$modalName'. " +
            "Persist with rememberSaveable (and a compact Saver if needed) so Activity Result delivery survives recreation -> ${line.trim()}"
    }

    private val SAF_AND_PHOTO_PICKER_MODAL_NAMES = listOf(
        "ChatLogHistorySheet",
        "LocalMeshManagerSheet",
        "RezStudioPlanWizardDialog",
        "OxpImportWizardDialog",
        "ObjectBackupExportDialog",
        "InventoryTexturePreviewDialog",
        "AssetUploadScreen",
        "ChangeThumbnailSheet",
        "LslScriptEditorDialog",
        "InventoryItemTagEditorDialog",
        "FloorplanEditorDialog",
        "EepEditorDialog",
    )

    private val MODAL_CALL_REGEX = Regex(
        """\b(${SAF_AND_PHOTO_PICKER_MODAL_NAMES.joinToString("|")})\s*\(""",
    )

    private val VOLATILE_REMEMBER_STATE_REGEX = Regex(
        """\b(?:val|var)\s+([A-Za-z_][A-Za-z0-9_]*)\s*(?:by|=)\s*remember(?:\s*\([^)]*\))?\s*\{\s*mutable(?:State|IntState|LongState)Of\b""",
    )

    private val DELEGATED_PROP_REGEX = Regex(
        """\bvar\s+([A-Za-z_][A-Za-z0-9_]*)\s+by\s+([A-Za-z_][A-Za-z0-9_]*)\b""",
    )

    private val PICKER_CONTRACT_NAMES = listOf(
        "OpenDocument",
        "OpenMultipleDocuments",
        "OpenDocumentTree",
        "CreateDocument",
        "GetContent",
        "GetMultipleContents",
        "PickVisualMedia",
        "PickMultipleVisualMedia",
    ).joinToString("|")

    private val LAUNCHER_DECLARATION_REGEX = Regex(
        """\b(?:val|var)\s+([A-Za-z_][A-Za-z0-9_]*)\s*(?::[^=]+)?=\s*(?:rememberLauncherForActivityResult|registerForActivityResult)\s*\(""",
    )

    private val PICKER_CONTRACT_REGEX = Regex(
        """\b(?:ActivityResultContracts\s*\.\s*)?(?:$PICKER_CONTRACT_NAMES)\s*\(""",
    )

    private val PICK_VISUAL_MEDIA_REQUEST_LAUNCH_REGEX = Regex(
        """\b([A-Za-z_][A-Za-z0-9_]*)\s*\.\s*launch\s*\(\s*PickVisualMediaRequest\s*\(""",
    )

    fun resolveMainKotlinRoots(repoRoot: File = UiSourceRootManifest.resolveRepoRoot()): List<File> = UiSourceRootManifest.resolveMainKotlinRoots(repoRoot)

    fun resolveAppMainRoot(): File = resolveMainKotlinRoots().first()

    fun scanDirectories(mainRoots: List<File> = resolveMainKotlinRoots()): List<Violation> {
        val violations = mutableListOf<Violation>()
        for ((relativePath, file) in UiSourceRootManifest.listKotlinFiles(mainRoots)) {
            violations += scanSource(relativePath, file.readText())
        }
        return violations
    }

    fun scanDirectory(mainRoot: File): List<Violation> = scanDirectories(listOf(mainRoot))

    fun scanSource(
        filePath: String,
        source: String,
    ): List<Violation> {
        val sanitized = maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val pickerLauncherNames = linkedSetOf<String>()

        for (match in LAUNCHER_DECLARATION_REGEX.findAll(sanitized)) {
            val launcherName = match.groupValues[1]
            val openParenIndex = match.range.last
            val args = extractParenthesizedContent(sanitized, openParenIndex) ?: continue
            if (PICKER_CONTRACT_REGEX.containsMatchIn(args)) {
                pickerLauncherNames += launcherName
            }
        }

        val violations = mutableListOf<Violation>()
        val seenLines = hashSetOf<Pair<Int, String>>()

        for (launcherName in pickerLauncherNames) {
            val rawLaunchRegex = Regex("""\b${Regex.escape(launcherName)}\s*\.\s*launch\s*\(""")
            for (match in rawLaunchRegex.findAll(sanitized)) {
                val lineNumber = countNewlinesBefore(source, match.range.first) + 1
                if (seenLines.add(lineNumber to launcherName)) {
                    violations += Violation(
                        filePath = filePath,
                        lineNumber = lineNumber,
                        launcherName = launcherName,
                        line = rawLines.getOrElse(lineNumber - 1) { "" },
                    )
                }
            }
        }

        // Also catch raw .launch(PickVisualMediaRequest(...)) even if the launcher was passed in as a parameter.
        for (match in PICK_VISUAL_MEDIA_REQUEST_LAUNCH_REGEX.findAll(sanitized)) {
            val launcherName = match.groupValues[1]
            val lineNumber = countNewlinesBefore(source, match.range.first) + 1
            if (seenLines.add(lineNumber to launcherName)) {
                violations += Violation(
                    filePath = filePath,
                    lineNumber = lineNumber,
                    launcherName = launcherName,
                    line = rawLines.getOrElse(lineNumber - 1) { "" },
                )
            }
        }

        return violations.sortedBy { it.lineNumber }
    }

    fun scanModalHostStateDirectories(
        mainRoots: List<File> = resolveMainKotlinRoots(),
    ): List<ModalHostStateViolation> {
        val sources = UiSourceRootManifest.listKotlinFiles(mainRoots).map { (relativePath, file) ->
            relativePath to file.readText()
        }
        return scanModalHostStateSources(sources)
    }

    fun scanModalHostStateSource(
        filePath: String,
        source: String,
    ): List<ModalHostStateViolation> = scanModalHostStateSources(listOf(filePath to source))

    fun scanModalHostStateSources(
        sources: List<Pair<String, String>>,
    ): List<ModalHostStateViolation> {
        data class VolatileDecl(
            val filePath: String,
            val lineNumber: Int,
            val stateName: String,
            val hostIdentifiers: Set<String>,
            val line: String,
        )

        val sanitizedByPath = LinkedHashMap<String, String>(sources.size)
        val rawLinesByPath = LinkedHashMap<String, List<String>>(sources.size)
        val declsByPath = LinkedHashMap<String, List<VolatileDecl>>(sources.size)
        val crossFileDecls = mutableListOf<VolatileDecl>()

        for ((filePath, source) in sources) {
            val sanitized = maskCommentsAndStrings(source)
            val rawLines = source.lines()
            sanitizedByPath[filePath] = sanitized
            rawLinesByPath[filePath] = rawLines

            val delegatedToProp = HashMap<String, MutableSet<String>>()
            for (match in DELEGATED_PROP_REGEX.findAll(sanitized)) {
                val propName = match.groupValues[1]
                val backingName = match.groupValues[2]
                val _ = delegatedToProp.getOrPut(backingName) { linkedSetOf() }.add(propName)
            }

            val fileDecls = mutableListOf<VolatileDecl>()
            for (match in VOLATILE_REMEMBER_STATE_REGEX.findAll(sanitized)) {
                val stateName = match.groupValues[1]
                val lineNumber = countNewlinesBefore(source, match.range.first) + 1
                val ids = linkedSetOf(stateName)
                if (stateName.endsWith("State") && stateName.length > "State".length) {
                    ids += stateName.removeSuffix("State")
                }
                delegatedToProp[stateName]?.let { ids += it }
                val decl = VolatileDecl(
                    filePath = filePath,
                    lineNumber = lineNumber,
                    stateName = stateName,
                    hostIdentifiers = ids,
                    line = rawLines.getOrElse(lineNumber - 1) { "" },
                )
                fileDecls += decl
                if (delegatedToProp.containsKey(stateName) || stateName.endsWith("State")) {
                    crossFileDecls += decl
                }
            }
            declsByPath[filePath] = fileDecls
        }

        val violations = mutableListOf<ModalHostStateViolation>()
        val seen = hashSetOf<Triple<String, Int, String>>()

        for ((filePath, sanitized) in sanitizedByPath) {
            val localDecls = declsByPath[filePath].orEmpty()
            val candidateDecls = if (crossFileDecls.isEmpty()) localDecls else (localDecls + crossFileDecls).distinct()
            if (candidateDecls.isEmpty()) continue

            for (modalMatch in MODAL_CALL_REGEX.findAll(sanitized)) {
                val modalName = modalMatch.groupValues[1]
                // Skip function definitions (`fun ModalName(`)
                val prefixStart = (modalMatch.range.first - 12).coerceAtLeast(0)
                val prefix = sanitized.substring(prefixStart, modalMatch.range.first)
                if (Regex("""\bfun\s+$""").containsMatchIn(prefix)) continue

                val guardWindow = extractGuardWindowBeforeCall(sanitized, modalMatch.range.first)
                if (guardWindow.isBlank()) continue

                for (decl in candidateDecls) {
                    val matched = decl.hostIdentifiers.any { id ->
                        val isLocal = decl.filePath == filePath
                        val pattern = if (isLocal) {
                            Regex("""(?:\bif\s*\([^)]*\b${Regex.escape(id)}\b|\b${Regex.escape(id)}\s*\?\.\s*let\b)""")
                        } else {
                            Regex("""(?:\bif\s*\([^)]*\.\s*${Regex.escape(id)}\b|\.\s*${Regex.escape(id)}\s*\?\.\s*let\b)""")
                        }
                        pattern.containsMatchIn(guardWindow)
                    }
                    if (matched && seen.add(Triple(decl.filePath, decl.lineNumber, modalName))) {
                        violations += ModalHostStateViolation(
                            filePath = decl.filePath,
                            lineNumber = decl.lineNumber,
                            stateName = decl.stateName,
                            modalName = modalName,
                            line = decl.line,
                        )
                    }
                }
            }
        }

        return violations.sortedWith(compareBy({ it.filePath }, { it.lineNumber }, { it.modalName }))
    }

    private fun extractGuardWindowBeforeCall(
        sanitized: String,
        callOffset: Int,
    ): String {
        val searchStart = (callOffset - 600).coerceAtLeast(0)
        // Walk backwards to find the innermost enclosing `{` before the modal call
        var depth = 0
        var i = callOffset - 1
        while (i >= searchStart) {
            when (sanitized[i]) {
                '}' -> depth++

                '{' -> {
                    if (depth == 0) {
                        var headerStart = i - 1
                        val minStart = (i - 240).coerceAtLeast(0)
                        while (headerStart >= minStart) {
                            val ch = sanitized[headerStart]
                            if (ch == '}' || ch == '{' || ch == ';') {
                                headerStart++
                                break
                            }
                            headerStart--
                        }
                        if (headerStart < minStart) headerStart = minStart
                        return sanitized.substring(headerStart, i)
                    }
                    depth--
                }
            }
            i--
        }
        return ""
    }

    private fun maskCommentsAndStrings(source: String): String {
        val out = StringBuilder(source.length)
        val n = source.length
        var i = 0
        while (i < n) {
            val ch = source[i]
            val next = if (i + 1 < n) source[i + 1] else '\u0000'
            when {
                // Line comment
                ch == '/' && next == '/' -> {
                    while (i < n && source[i] != '\n') {
                        out.append(' ')
                        i++
                    }
                }

                // Block comment (Kotlin supports nested block comments)
                ch == '/' && next == '*' -> {
                    var depth = 1
                    out.append("  ")
                    i += 2
                    while (i < n && depth > 0) {
                        val cur = source[i]
                        val nxt = if (i + 1 < n) source[i + 1] else '\u0000'
                        when {
                            cur == '/' && nxt == '*' -> {
                                depth++
                                out.append("  ")
                                i += 2
                            }

                            cur == '*' && nxt == '/' -> {
                                depth--
                                out.append("  ")
                                i += 2
                            }

                            else -> {
                                out.append(if (cur == '\n') '\n' else ' ')
                                i++
                            }
                        }
                    }
                }

                // Triple-quoted string literal
                ch == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"' -> {
                    out.append("S  ")
                    i += 3
                    while (i < n) {
                        if (source[i] == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                            out.append("   ")
                            i += 3
                            break
                        }
                        out.append(if (source[i] == '\n') '\n' else ' ')
                        i++
                    }
                }

                // Single-line string literal
                ch == '"' -> {
                    out.append('S')
                    i++
                    while (i < n) {
                        val cur = source[i]
                        if (cur == '\\' && i + 1 < n) {
                            out.append(' ')
                            out.append(if (source[i + 1] == '\n') '\n' else ' ')
                            i += 2
                        } else if (cur == '"') {
                            out.append(' ')
                            i++
                            break
                        } else {
                            out.append(if (cur == '\n') '\n' else ' ')
                            i++
                        }
                    }
                }

                else -> {
                    out.append(ch)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun extractParenthesizedContent(
        sanitized: String,
        openParenIndex: Int,
    ): String? {
        var depth = 0
        var i = openParenIndex
        while (i < sanitized.length) {
            when (sanitized[i]) {
                '(' -> depth++

                ')' -> {
                    depth--
                    if (depth == 0) {
                        return sanitized.substring(openParenIndex + 1, i)
                    }
                }
            }
            i++
        }
        return null
    }

    private fun countNewlinesBefore(
        text: String,
        offset: Int,
    ): Int {
        var newlines = 0
        for (i in 0 until offset.coerceAtMost(text.length)) {
            if (text[i] == '\n') newlines++
        }
        return newlines
    }
}
