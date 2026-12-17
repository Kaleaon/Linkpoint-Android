package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SluaAssetUploadTest {

    @Test
    fun detectsAndInspectsLuauAndSluaScriptsAsScriptsNotNotecards() {
        val sluaSource = "-- Greeter\nlocal function hi()\n    ll.Say(0, 'Hello')\nend\n".toByteArray(Charsets.UTF_8)

        assertEquals(
            UploadAssetKind.TEXT,
            AssetUploadLogic.detectKind("greeter.luau", sluaSource, UploadAssetKind.MESH),
        )
        assertEquals(
            UploadAssetKind.TEXT,
            AssetUploadLogic.detectKind("greeter.slua", sluaSource, UploadAssetKind.MESH),
        )

        val luauInspection = AssetUploadLogic.inspectText(sluaSource, "greeter.luau")
        assertTrue(luauInspection.isSluaScript)
        assertFalse(luauInspection.isLslScript)
        assertTrue(luauInspection.isScript)

        val sluaInspection = AssetUploadLogic.inspectText(sluaSource, "greeter.slua")
        assertTrue(sluaInspection.isSluaScript)
        assertFalse(sluaInspection.isLslScript)
        assertTrue(sluaInspection.isScript)

        val lslInspection = AssetUploadLogic.inspectText(
            "default { state_entry() { llSay(0, \"Hi\"); } }".toByteArray(Charsets.UTF_8),
            "door.lsl",
        )
        assertTrue(lslInspection.isLslScript)
        assertFalse(lslInspection.isSluaScript)
        assertTrue(lslInspection.isScript)

        val notecardInspection = AssetUploadLogic.inspectText(
            "Welcome to my shop!\nOpen daily.".toByteArray(Charsets.UTF_8),
            "readme.txt",
        )
        assertFalse(notecardInspection.isLslScript)
        assertFalse(notecardInspection.isSluaScript)
        assertFalse(notecardInspection.isScript)

        assertEquals(".txt, .lsl, .luau, .slua", UploadAssetKind.TEXT.extensionsLabel)
    }

    @Test
    fun inspectTextDoesNotMisclassifyEnglishNotecardsContainingLlDotWordsAsSlua() {
        val englishNotecard = (
            "Welcome to our local mall. Everything works well. " +
                "The function room is open to all.\n" +
                "Visit the mall.We host local events."
            ).toByteArray(Charsets.UTF_8)
        val notecardInspection = AssetUploadLogic.inspectText(englishNotecard, "welcome.txt")
        assertFalse(notecardInspection.isSluaScript)
        assertFalse(notecardInspection.isLslScript)
        assertFalse(notecardInspection.isScript)

        val nonWordBoundedKeyword = "Note: ll.Say mentioned in malfunction report.".toByteArray(Charsets.UTF_8)
        val malfunctionInspection = AssetUploadLogic.inspectText(nonWordBoundedKeyword, "report.txt")
        assertFalse(malfunctionInspection.isSluaScript)
        assertFalse(malfunctionInspection.isScript)

        val sluaInTxt = "local function greet()\n    ll.Say(0, 'Hello')\nend\n".toByteArray(Charsets.UTF_8)
        val sluaTxtInspection = AssetUploadLogic.inspectText(sluaInTxt, "snippet.txt")
        assertTrue(sluaTxtInspection.isSluaScript)
        assertFalse(sluaTxtInspection.isLslScript)
        assertTrue(sluaTxtInspection.isScript)
    }
}
