package app.linkpoint.viewer.diagnostics

import java.io.File
import java.nio.file.Files

/** Same-filesystem diagnostic undo operations. Never replace a destination or erase failed restores. */
internal object UndoStagingFiles {
    fun move(source: File, target: File): Boolean = runCatching {
        val _ = Files.move(source.toPath(), target.toPath())
        true
    }.getOrDefault(false)

    fun stage(files: List<File>, stagingDir: File): Boolean {
        val moved = mutableListOf<File>()
        for (file in files) {
            val staged = File(stagingDir, file.name)
            if (!move(file, staged)) {
                // A rollback may itself collide or fail. Keep all remaining staged bytes.
                for (original in moved.asReversed()) {
                    val _ = move(File(stagingDir, original.name), original)
                }
                val _ = stagingDir.delete()
                return false
            }
            moved += file
        }
        return true
    }

    fun copySnapshot(files: List<File>, stagingDir: File): Boolean = files.all { source ->
        runCatching {
            val _ = Files.copy(source.toPath(), File(stagingDir, source.name).toPath())
            true
        }.getOrDefault(false)
    }

    fun restore(stagingDir: File, reportsDir: File): Boolean {
        val files = stagingDir.listFiles() ?: return false
        var success = true
        for (file in files) {
            if (!file.isFile || !move(file, File(reportsDir, file.name))) success = false
        }
        if (success) success = stagingDir.delete()
        return success
    }
}
