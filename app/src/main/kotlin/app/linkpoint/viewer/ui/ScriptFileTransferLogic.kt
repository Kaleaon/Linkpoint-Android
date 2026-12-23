package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ScriptLanguage
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

internal sealed interface ScriptFileDecodeResult {
    data class Success(
        val text: String,
    ) : ScriptFileDecodeResult

    sealed interface Error : ScriptFileDecodeResult {
        data class TooLarge(
            val maxBytes: Int,
        ) : Error

        data object InvalidUtf8 : Error

        data object BinaryContent : Error
    }
}

internal data class ScriptFilePermissions(
    val canLoadFromFile: Boolean,
    val canSaveToFile: Boolean,
    val showSavePreprocessed: Boolean,
    val canSavePreprocessed: Boolean,
)

internal enum class ScriptExportKind {
    SOURCE,
    PREPROCESSED,
}

/**
 * Pure-Kotlin validation, filename sanitization, and permission-gating helpers for LSL / SLua
 * local file import and export via Android Storage Access Framework (SAF).
 */
internal object ScriptFileTransferLogic {
    const val MAX_SCRIPT_FILE_BYTES: Int = 256 * 1024
    const val MAX_SCRIPT_FILE_KIB: Int = MAX_SCRIPT_FILE_BYTES / 1024
    private const val MAX_FILE_STEM_LENGTH: Int = 120
    private const val DEFAULT_FILE_STEM: String = "script"
    private const val UTF8_BOM: String = "\uFEFF"

    val OPEN_DOCUMENT_MIME_TYPES: Array<String> = arrayOf(
        "text/plain",
        "text/*",
        "application/octet-stream",
        "*/*",
    )

    private val UNSAFE_FILENAME_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F]""")
    private val KNOWN_SCRIPT_EXTENSIONS = Regex("""\.(lsl|luau)$""", RegexOption.IGNORE_CASE)

    fun resolvePermissions(
        canShowEditorTools: Boolean,
        readOnly: Boolean,
        canCopy: Boolean,
        activeTab: LslEditorTab,
        isLslTarget: Boolean,
        preprocessorEnabled: Boolean,
        hasPreprocessedOutput: Boolean,
        preprocessorRunning: Boolean,
    ): ScriptFilePermissions {
        val canLoad = canShowEditorTools && !readOnly && activeTab == LslEditorTab.SOURCE
        val canSave = canShowEditorTools && !readOnly && canCopy
        val showPreproc = isLslTarget && preprocessorEnabled
        val canSavePreproc = canSave && showPreproc && hasPreprocessedOutput && !preprocessorRunning
        return ScriptFilePermissions(
            canLoadFromFile = canLoad,
            canSaveToFile = canSave,
            showSavePreprocessed = showPreproc,
            canSavePreprocessed = canSavePreproc,
        )
    }

    /**
     * Reads up to [maxBytes] + 1 bytes from [stream] so oversized files are rejected without
     * buffering arbitrarily large payloads in memory.
     */
    fun readBoundedBytes(
        stream: InputStream,
        maxBytes: Int = MAX_SCRIPT_FILE_BYTES,
    ): ByteArray {
        val limit = maxBytes.coerceAtLeast(0) + 1
        val output = ByteArrayOutputStream(minOf(limit, 8192))
        val buffer = ByteArray(8192)
        var total = 0
        while (total < limit) {
            val toRead = minOf(buffer.size, limit - total)
            val read = stream.read(buffer, 0, toRead)
            if (read <= 0) break
            output.write(buffer, 0, read)
            total += read
        }
        return output.toByteArray()
    }

    /**
     * Validates and decodes an imported script file payload:
     * 1. Enforces the [maxBytes] (256 KiB) cap.
     * 2. Rejects binary NUL bytes and malformed UTF-8 sequences.
     * 3. Strips a leading UTF-8 BOM (`U+FEFF`).
     * 4. Normalizes `\r\n` and `\r` line endings to `\n`.
     */
    fun decodeImportedScript(
        bytes: ByteArray,
        maxBytes: Int = MAX_SCRIPT_FILE_BYTES,
    ): ScriptFileDecodeResult {
        if (bytes.size > maxBytes) {
            return ScriptFileDecodeResult.Error.TooLarge(maxBytes = maxBytes)
        }
        for (b in bytes) {
            if (b == 0.toByte()) {
                return ScriptFileDecodeResult.Error.BinaryContent
            }
        }
        val decoded = try {
            Charsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            return ScriptFileDecodeResult.Error.InvalidUtf8
        }
        val normalized = decoded
            .removePrefix(UTF8_BOM)
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        return ScriptFileDecodeResult.Success(text = normalized)
    }

    /**
     * Builds a sanitized default export filename from [scriptName] with the extension matching
     * [language] (`.luau` for SLua, `.lsl` for LSL) or `_preprocessed.lsl` when exporting
     * preprocessed LSL output.
     */
    fun suggestedExportFileName(
        scriptName: String,
        language: ScriptLanguage,
        preprocessed: Boolean = false,
    ): String {
        val stripped = scriptName.trim().replace(KNOWN_SCRIPT_EXTENSIONS, "")
        val sanitized = stripped
            .replace(UNSAFE_FILENAME_CHARS, "_")
            .trim { it.isWhitespace() || it == '.' }
            .take(MAX_FILE_STEM_LENGTH)
            .trimEnd { it.isWhitespace() || it == '.' }
        val stem = sanitized.ifBlank { DEFAULT_FILE_STEM }
        return when {
            preprocessed && language == ScriptLanguage.LSL -> "${stem}_preprocessed.lsl"
            language == ScriptLanguage.SLUA -> "$stem.luau"
            else -> "$stem.lsl"
        }
    }
}
