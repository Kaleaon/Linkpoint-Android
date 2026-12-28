package app.linkpoint.viewer.data

import app.linkpoint.core.model.ScriptDialogMacroStep
import app.linkpoint.core.model.ScriptDialogMacroStepKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

class ScriptDialogShortcutsStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun codecRoundTripsSpecialCharactersAndTextBoxSteps() {
        val objId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val macroId = UUID.randomUUID()
        val snapshot = ScriptDialogShortcutsCodec.Snapshot(
            pins = listOf(
                ScriptDialogPinnedButton(
                    objectId = objId,
                    objectName = "Sofa | Deluxe\\v2",
                    ownerId = ownerId,
                    label = "Sit | Relax\\Now",
                    pinnedAtEpochMs = 1_700_000_000_000L,
                ),
            ),
            macros = listOf(
                ScriptDialogMacro(
                    id = macroId,
                    name = "Pose: A;B | C\\D",
                    objectId = objId,
                    objectName = "Sofa | Deluxe\\v2",
                    ownerId = ownerId,
                    steps = listOf(
                        ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Singles;1:2"),
                        ScriptDialogMacroStep(ScriptDialogMacroStepKind.TEXT, "Line 1\nLine 2 | : ; \\"),
                    ),
                    updatedAtEpochMs = 1_700_000_000_500L,
                ),
            ),
        )

        val encoded = ScriptDialogShortcutsCodec.encode(snapshot)
        val decoded = ScriptDialogShortcutsCodec.decode(encoded)

        assertEquals(1, decoded.pins.size)
        assertEquals("Sit | Relax\\Now", decoded.pins[0].label)
        assertEquals("Sofa | Deluxe\\v2", decoded.pins[0].objectName)
        assertEquals(ownerId, decoded.pins[0].ownerId)

        assertEquals(1, decoded.macros.size)
        assertEquals(macroId, decoded.macros[0].id)
        assertEquals("Pose: A;B | C\\D", decoded.macros[0].name)
        assertEquals(2, decoded.macros[0].steps.size)
        assertEquals(ScriptDialogMacroStepKind.BUTTON, decoded.macros[0].steps[0].kind)
        assertEquals("Singles;1:2", decoded.macros[0].steps[0].value)
        assertEquals(ScriptDialogMacroStepKind.TEXT, decoded.macros[0].steps[1].kind)
        assertEquals("Line 1\nLine 2 | : ; \\", decoded.macros[0].steps[1].value)
    }

    @Test
    fun storePersistsPinsAndMacrosAcrossRestartsWithAccountIsolationAndReRezFallback() {
        val rootDir = tempFolder.newFolder("script_dialog_shortcuts")
        val store1 = ScriptDialogShortcutsStore(rootDir)
        val accountA = "agni__alice_resident"
        val accountB = "aditi__bob_resident"
        val originalObjId = UUID.randomUUID()
        val reRezzedObjId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()

        // Pin two buttons and save a 3-step macro under accountA.
        assertTrue(store1.togglePinnedButton(accountA, originalObjId, "Cozy Lounge Sofa v4", ownerId, "Stand", nowMs = 100L))
        assertTrue(store1.togglePinnedButton(accountA, originalObjId, "Cozy Lounge Sofa v4", ownerId, "Adjust", nowMs = 200L))
        val saved = store1.saveMacro(
            accountA,
            ScriptDialogMacro(
                id = UUID.randomUUID(),
                name = "Book Read",
                objectId = originalObjId,
                objectName = "Cozy Lounge Sofa v4",
                ownerId = ownerId,
                steps = listOf(
                    ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Singles"),
                    ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Lounge"),
                    ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Book Read"),
                ),
                updatedAtEpochMs = 300L,
            ),
        )

        // Simulate app restart with a fresh store instance.
        val store2 = ScriptDialogShortcutsStore(rootDir)
        val loadedExact = store2.loadForDialog(accountA, originalObjId, "Cozy Lounge Sofa v4", ownerId)
        assertEquals(listOf("Adjust", "Stand"), loadedExact.pinnedButtons.map { it.label })
        assertEquals(listOf("Book Read"), loadedExact.macros.map { it.name })
        assertEquals(3, loadedExact.macros.first().steps.size)

        // Re-rezzed copy with new objectId but same (objectName, ownerId) inherits shortcuts.
        val loadedFallback = store2.loadForDialog(accountA, reRezzedObjId, "cozy lounge sofa v4", ownerId)
        assertEquals(listOf("Adjust", "Stand"), loadedFallback.pinnedButtons.map { it.label })
        assertEquals(listOf("Book Read"), loadedFallback.macros.map { it.name })

        // Different account/grid scope is strictly isolated.
        val loadedOtherAccount = store2.loadForDialog(accountB, originalObjId, "Cozy Lounge Sofa v4", ownerId)
        assertTrue(loadedOtherAccount.pinnedButtons.isEmpty())
        assertTrue(loadedOtherAccount.macros.isEmpty())

        // Second toggle unpins "Stand" (even via re-rezzed objectId).
        assertFalse(store2.togglePinnedButton(accountA, reRezzedObjId, "Cozy Lounge Sofa v4", ownerId, "Stand"))
        val afterUnpin = store2.loadForDialog(accountA, originalObjId, "Cozy Lounge Sofa v4", ownerId)
        assertEquals(listOf("Adjust"), afterUnpin.pinnedButtons.map { it.label })

        // Deleting macro removes it.
        assertTrue(store2.deleteMacro(accountA, saved.id))
        assertTrue(store2.loadForDialog(accountA, originalObjId, "Cozy Lounge Sofa v4", ownerId).macros.isEmpty())

        // Clearing account removes remaining files.
        assertTrue(store2.clearAccount(accountA))
        assertTrue(store2.loadForDialog(accountA, originalObjId, "Cozy Lounge Sofa v4", ownerId).pinnedButtons.isEmpty())
    }
}
