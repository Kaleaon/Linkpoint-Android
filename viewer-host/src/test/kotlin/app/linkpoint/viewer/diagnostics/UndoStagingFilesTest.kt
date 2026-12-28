package app.linkpoint.viewer.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UndoStagingFilesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun failedStageRollsBackEarlierMoveAndDoesNotOverwriteCollision() {
        val reports = tmp.newFolder("reports")
        val staged = tmp.newFolder("staged")
        val first = File(reports, "first.json").apply { writeText("first") }
        val second = File(reports, "second.jpg").apply { writeText("second") }
        val collision = File(staged, second.name).apply { writeText("existing") }

        assertFalse(UndoStagingFiles.stage(listOf(first, second), staged))
        assertEquals("first", first.readText())
        assertEquals("second", second.readText())
        assertEquals("existing", collision.readText())
    }

    @Test
    fun restoreRetainsCollidingOriginalAndReportsPartialFailure() {
        val reports = tmp.newFolder("reports")
        val staged = tmp.newFolder("staged")
        val first = File(staged, "first.json").apply { writeText("first") }
        val second = File(staged, "second.jpg").apply { writeText("second") }
        val collision = File(reports, second.name).apply { writeText("newer") }

        assertFalse(UndoStagingFiles.restore(staged, reports))
        assertEquals("first", File(reports, first.name).readText())
        assertEquals("newer", collision.readText())
        assertEquals("second", second.readText())
    }

    @Test
    fun failedRestoreWithMissingDestinationRetainsAllBytes() {
        val staged = tmp.newFolder("staged")
        val first = File(staged, "first.json").apply { writeText("first") }
        val second = File(staged, "second.jpg").apply { writeText("second") }

        assertFalse(UndoStagingFiles.restore(staged, File(tmp.root, "missing")))
        assertEquals("first", first.readText())
        assertEquals("second", second.readText())
    }

    @Test
    fun successfulRoundTripRemovesOnlyEmptyStagingDirectory() {
        val reports = tmp.newFolder("reports")
        val staged = tmp.newFolder("staged")
        val first = File(reports, "first.json").apply { writeText("first") }
        val second = File(reports, "second.jpg").apply { writeText("second") }

        assertTrue(UndoStagingFiles.stage(listOf(first, second), staged))
        assertFalse(first.exists())
        assertFalse(second.exists())
        assertTrue(UndoStagingFiles.restore(staged, reports))
        assertEquals("first", first.readText())
        assertEquals("second", second.readText())
        assertFalse(staged.exists())
    }

    @Test
    fun failedSnapshotCopyDoesNotModifySourceOrExistingTarget() {
        val reports = tmp.newFolder("reports")
        val staged = tmp.newFolder("staged")
        val first = File(reports, "first.json").apply { writeText("first") }
        val existing = File(staged, first.name).apply { writeText("existing") }

        assertFalse(UndoStagingFiles.copySnapshot(listOf(first), staged))
        assertEquals("first", first.readText())
        assertEquals("existing", existing.readText())
    }
}
