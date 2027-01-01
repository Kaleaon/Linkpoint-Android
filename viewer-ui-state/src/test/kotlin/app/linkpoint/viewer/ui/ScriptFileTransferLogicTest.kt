package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ScriptLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class ScriptFileTransferLogicTest {

    @Test
    fun suggestedExportFileNameAppendsExtensionMatchingLanguage() {
        assertEquals(
            "door_controller.lsl",
            ScriptFileTransferLogic.suggestedExportFileName("door_controller", ScriptLanguage.LSL),
        )
        assertEquals(
            "door_controller.luau",
            ScriptFileTransferLogic.suggestedExportFileName("door_controller", ScriptLanguage.SLUA),
        )
        assertEquals(
            "door_controller_preprocessed.lsl",
            ScriptFileTransferLogic.suggestedExportFileName(
                scriptName = "door_controller",
                language = ScriptLanguage.LSL,
                preprocessed = true,
            ),
        )
    }

    @Test
    fun suggestedExportFileNameAvoidsDoubleExtensionsAndSanitizesUnsafeCharacters() {
        assertEquals(
            "greeter.lsl",
            ScriptFileTransferLogic.suggestedExportFileName("greeter.LSL", ScriptLanguage.LSL),
        )
        assertEquals(
            "greeter_preprocessed.lsl",
            ScriptFileTransferLogic.suggestedExportFileName("greeter.lsl", ScriptLanguage.LSL, preprocessed = true),
        )
        assertEquals(
            "greeter.luau",
            ScriptFileTransferLogic.suggestedExportFileName("greeter.luau", ScriptLanguage.SLUA),
        )
        assertEquals(
            "door_v1_2_final.lsl",
            ScriptFileTransferLogic.suggestedExportFileName("  door/v1:2*final  ", ScriptLanguage.LSL),
        )
        assertEquals(
            "script.lsl",
            ScriptFileTransferLogic.suggestedExportFileName("   ...   ", ScriptLanguage.LSL),
        )
        assertEquals(
            "script.luau",
            ScriptFileTransferLogic.suggestedExportFileName("", ScriptLanguage.SLUA),
        )
    }

    @Test
    fun decodeImportedScriptStripsBomAndNormalizesLineEndings() {
        val raw = "\uFEFFdefault\r\n{\r\n    state_entry()\r    {\r\n        llSay(0, \"Café\");\r\n    }\r\n}"
        val result = ScriptFileTransferLogic.decodeImportedScript(raw.toByteArray(Charsets.UTF_8))
        assertEquals(
            ScriptFileDecodeResult.Success(
                "default\n{\n    state_entry()\n    {\n        llSay(0, \"Café\");\n    }\n}",
            ),
            result,
        )
    }

    @Test
    fun decodeImportedScriptEnforces256KiBSizeCap() {
        val exactCap = ByteArray(ScriptFileTransferLogic.MAX_SCRIPT_FILE_BYTES) { 'a'.code.toByte() }
        val exactResult = ScriptFileTransferLogic.decodeImportedScript(exactCap)
        assertTrue(exactResult is ScriptFileDecodeResult.Success)
        assertEquals(ScriptFileTransferLogic.MAX_SCRIPT_FILE_BYTES, (exactResult as ScriptFileDecodeResult.Success).text.length)

        val overCap = ByteArray(ScriptFileTransferLogic.MAX_SCRIPT_FILE_BYTES + 1) { 'a'.code.toByte() }
        val overResult = ScriptFileTransferLogic.decodeImportedScript(overCap)
        assertEquals(
            ScriptFileDecodeResult.Error.TooLarge(ScriptFileTransferLogic.MAX_SCRIPT_FILE_BYTES),
            overResult,
        )
    }

    @Test
    fun readBoundedBytesStopsAtMaxBytesPlusOne() {
        val largeStream = ByteArrayInputStream(ByteArray(ScriptFileTransferLogic.MAX_SCRIPT_FILE_BYTES + 4096) { 'x'.code.toByte() })
        val read = ScriptFileTransferLogic.readBoundedBytes(largeStream)
        assertEquals(ScriptFileTransferLogic.MAX_SCRIPT_FILE_BYTES + 1, read.size)
        assertEquals(
            ScriptFileDecodeResult.Error.TooLarge(ScriptFileTransferLogic.MAX_SCRIPT_FILE_BYTES),
            ScriptFileTransferLogic.decodeImportedScript(read),
        )
    }

    @Test
    fun decodeImportedScriptRejectsInvalidUtf8AndBinaryContent() {
        val invalidUtf8 = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x80.toByte())
        assertEquals(
            ScriptFileDecodeResult.Error.InvalidUtf8,
            ScriptFileTransferLogic.decodeImportedScript(invalidUtf8),
        )

        val binaryWithNul = byteArrayOf('d'.code.toByte(), 'e'.code.toByte(), 0x00, 'f'.code.toByte())
        assertEquals(
            ScriptFileDecodeResult.Error.BinaryContent,
            ScriptFileTransferLogic.decodeImportedScript(binaryWithNul),
        )
    }

    @Test
    fun resolvePermissionsGatesLoadSaveAndPreprocessedActions() {
        val editableCopyable = ScriptFileTransferLogic.resolvePermissions(
            canShowEditorTools = true,
            readOnly = false,
            canCopy = true,
            activeTab = LslEditorTab.SOURCE,
            isLslTarget = true,
            preprocessorEnabled = true,
            hasPreprocessedOutput = true,
            preprocessorRunning = false,
        )
        assertTrue(editableCopyable.canLoadFromFile)
        assertTrue(editableCopyable.canSaveToFile)
        assertTrue(editableCopyable.showSavePreprocessed)
        assertTrue(editableCopyable.canSavePreprocessed)

        val preprocessedTab = ScriptFileTransferLogic.resolvePermissions(
            canShowEditorTools = true,
            readOnly = false,
            canCopy = true,
            activeTab = LslEditorTab.PREPROCESSED,
            isLslTarget = true,
            preprocessorEnabled = true,
            hasPreprocessedOutput = true,
            preprocessorRunning = false,
        )
        assertFalse(preprocessedTab.canLoadFromFile)
        assertTrue(preprocessedTab.canSaveToFile)
        assertTrue(preprocessedTab.canSavePreprocessed)

        val readOnlyPerms = ScriptFileTransferLogic.resolvePermissions(
            canShowEditorTools = true,
            readOnly = true,
            canCopy = true,
            activeTab = LslEditorTab.SOURCE,
            isLslTarget = true,
            preprocessorEnabled = true,
            hasPreprocessedOutput = true,
            preprocessorRunning = false,
        )
        assertFalse(readOnlyPerms.canLoadFromFile)
        assertFalse(readOnlyPerms.canSaveToFile)
        assertFalse(readOnlyPerms.canSavePreprocessed)

        val noCopyPerms = ScriptFileTransferLogic.resolvePermissions(
            canShowEditorTools = true,
            readOnly = false,
            canCopy = false,
            activeTab = LslEditorTab.SOURCE,
            isLslTarget = true,
            preprocessorEnabled = true,
            hasPreprocessedOutput = true,
            preprocessorRunning = false,
        )
        assertTrue(noCopyPerms.canLoadFromFile)
        assertFalse(noCopyPerms.canSaveToFile)
        assertFalse(noCopyPerms.canSavePreprocessed)

        val restrictedToolsHidden = ScriptFileTransferLogic.resolvePermissions(
            canShowEditorTools = false,
            readOnly = true,
            canCopy = false,
            activeTab = LslEditorTab.SOURCE,
            isLslTarget = true,
            preprocessorEnabled = false,
            hasPreprocessedOutput = false,
            preprocessorRunning = false,
        )
        assertFalse(restrictedToolsHidden.canLoadFromFile)
        assertFalse(restrictedToolsHidden.canSaveToFile)
        assertFalse(restrictedToolsHidden.showSavePreprocessed)
        assertFalse(restrictedToolsHidden.canSavePreprocessed)

        val sluaTarget = ScriptFileTransferLogic.resolvePermissions(
            canShowEditorTools = true,
            readOnly = false,
            canCopy = true,
            activeTab = LslEditorTab.SOURCE,
            isLslTarget = false,
            preprocessorEnabled = true,
            hasPreprocessedOutput = true,
            preprocessorRunning = false,
        )
        assertTrue(sluaTarget.canLoadFromFile)
        assertTrue(sluaTarget.canSaveToFile)
        assertFalse(sluaTarget.showSavePreprocessed)
        assertFalse(sluaTarget.canSavePreprocessed)
    }
}
