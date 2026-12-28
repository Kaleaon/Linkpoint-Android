package app.linkpoint.viewer.diagnostics

import android.content.SharedPreferences
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AutoBugReporterUndoTest {
    @Test
    fun snapshotClearAndRestoreRoundTripsCapturedBugReports() {
        val reportsDir = Files.createTempDirectory("bug-reporter-undo-test").toFile()
        try {
            val testDispatcher = StandardTestDispatcher()
            val prefs = Prefs(InMemorySharedPreferences())
            val reporter =
                AutoBugReporter(
                    context = null,
                    prefs = prefs,
                    reportsDir = reportsDir,
                    installDefaultHandler = false,
                    ioDispatcher = testDispatcher,
                )
            testDispatcher.scheduler.advanceUntilIdle()
            reporter.captureException(
                throwable = IllegalStateException("Synthetic failure 1"),
                title = "First crash",
                syncToDisk = true,
            )
            reporter.captureException(
                throwable = IllegalArgumentException("Synthetic failure 2"),
                title = "Second crash",
                syncToDisk = true,
            )

            assertEquals(2, reporter.reports.value.size)
            val beforeIds = reporter.reports.value.map { it.id }

            val snapshot = reporter.snapshotReports()
            reporter.clearAll()
            assertTrue("clearAll must empty reports list", reporter.reports.value.isEmpty())
            testDispatcher.scheduler.advanceUntilIdle()
            val remainingReportFiles =
                reportsDir
                    .listFiles()
                    .orEmpty()
                    .filter { it.isFile && it.name != ".session_context" }
            assertTrue(
                "clearAll must clear persisted report files while preserving hidden staging directory",
                remainingReportFiles.isEmpty(),
            )

            reporter.restoreReports(snapshot)
            assertEquals(2, reporter.reports.value.size)
            assertEquals(
                beforeIds.toSet(),
                reporter.reports.value
                    .map { it.id }
                    .toSet(),
            )
            testDispatcher.scheduler.advanceUntilIdle()
            assertFalse(
                "Staging directory must be pruned after restore",
                File(reportsDir, AutoBugReporter.UNDO_STAGING_DIR_NAME).exists(),
            )

            // Verify restored reports were also re-persisted on disk for a fresh instance.
            val reloaded =
                AutoBugReporter(
                    context = null,
                    prefs = prefs,
                    reportsDir = reportsDir,
                    installDefaultHandler = false,
                    ioDispatcher = testDispatcher,
                )
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(
                beforeIds.toSet(),
                reloaded.reports.value
                    .map { it.id }
                    .toSet(),
            )
        } finally {
            val _ = reportsDir.deleteRecursively()
        }
    }

    @Test
    fun clearAllForUndoAndRestoreRoundTripsFilesAndPreservesSessionContext() {
        val reportsDir = Files.createTempDirectory("bug-reporter-staged-undo-test").toFile()
        try {
            val testDispatcher = StandardTestDispatcher()
            val prefs = Prefs(InMemorySharedPreferences())
            val reporter =
                AutoBugReporter(
                    context = null,
                    prefs = prefs,
                    reportsDir = reportsDir,
                    installDefaultHandler = false,
                    ioDispatcher = testDispatcher,
                )
            testDispatcher.scheduler.advanceUntilIdle()
            val fatal =
                reporter.captureException(
                    throwable = IllegalStateException("Fatal failure"),
                    severity = BugReportSeverity.FATAL_CRASH,
                    title = "Fatal crash",
                    syncToDisk = true,
                )!!
            val nonFatal =
                reporter.captureException(
                    throwable = IllegalArgumentException("Non-fatal failure"),
                    title = "Non-fatal",
                    syncToDisk = true,
                )!!
            val snapshotFile = File(reportsDir, "${nonFatal.id}.snapshot.jpg")
            snapshotFile.writeBytes(byteArrayOf(1, 2, 3, 4))
            val sessionContextFile = File(reportsDir, ".session_context")
            sessionContextFile.writeText("""{"currentScreen":"BugReport"}""")

            runTest(testDispatcher) {
                val handle = reporter.clearAllForUndoAsync()
                assertEquals(2, handle.clearedCount)
                assertEquals(fatal.id, handle.pendingCrashId)
                assertTrue("Reports must be empty after clearAllForUndoAsync", reporter.reports.value.isEmpty())
                assertNull("Pending crash prompt must clear after clearAllForUndoAsync", reporter.pendingCrashPrompt.value)
                assertTrue(".session_context must remain intact", sessionContextFile.isFile)
                assertFalse("Report JSON must move out of reportsDir", File(reportsDir, "${fatal.id}.json").exists())
                assertFalse("Snapshot attachment must move out of reportsDir", snapshotFile.exists())

                val stagingDir = File(File(reportsDir, AutoBugReporter.UNDO_STAGING_DIR_NAME), handle.token)
                assertTrue("Staged JSON must exist in .undo_staging/<token>", File(stagingDir, "${fatal.id}.json").isFile)
                assertTrue("Staged snapshot must exist in .undo_staging/<token>", File(stagingDir, snapshotFile.name).isFile)

                reporter.restoreClearedReportsAsync(handle)
                assertEquals(
                    setOf(fatal.id, nonFatal.id),
                    reporter.reports.value
                        .map { it.id }
                        .toSet(),
                )
                assertEquals(fatal.id, reporter.pendingCrashPrompt.value?.id)
                assertTrue("Restored JSON must exist in reportsDir", File(reportsDir, "${fatal.id}.json").isFile)
                assertTrue("Restored snapshot must exist in reportsDir", snapshotFile.isFile)
                assertFalse(
                    "Staging directory must be cleaned up after restore",
                    File(reportsDir, AutoBugReporter.UNDO_STAGING_DIR_NAME).exists(),
                )
            }
        } finally {
            val _ = reportsDir.deleteRecursively()
        }
    }

    @Test
    fun discardUndoClearDeletesStagingDirectoryAndMakesRestoreNoOp() {
        val reportsDir = Files.createTempDirectory("bug-reporter-discard-undo-test").toFile()
        try {
            val testDispatcher = StandardTestDispatcher()
            val prefs = Prefs(InMemorySharedPreferences())
            val reporter =
                AutoBugReporter(
                    context = null,
                    prefs = prefs,
                    reportsDir = reportsDir,
                    installDefaultHandler = false,
                    ioDispatcher = testDispatcher,
                )
            testDispatcher.scheduler.advanceUntilIdle()
            val _ =
                reporter.captureException(
                    throwable = IllegalStateException("Discardable failure"),
                    title = "Discardable",
                    syncToDisk = true,
                )

            runTest(testDispatcher) {
                val handle = reporter.clearAllForUndoAsync()
                val stagingRoot = File(reportsDir, AutoBugReporter.UNDO_STAGING_DIR_NAME)
                assertTrue("Staging directory must exist before discard", File(stagingRoot, handle.token).isDirectory)

                reporter.discardUndoClear(handle)
                reporter.awaitPendingDiskWork()
                assertFalse("Staging root must be removed after discard", stagingRoot.exists())

                // Restoring a discarded handle must be a safe no-op.
                reporter.restoreClearedReportsAsync(handle)
                assertTrue("Reports must remain empty after restoring discarded handle", reporter.reports.value.isEmpty())
            }
        } finally {
            val _ = reportsDir.deleteRecursively()
        }
    }

    @Test
    fun startupLoadFromDiskPreservesRecoverableOrphanedUndoStagingDirectories() {
        val reportsDir = Files.createTempDirectory("bug-reporter-orphan-staging-test").toFile()
        try {
            val orphanDir = File(File(reportsDir, AutoBugReporter.UNDO_STAGING_DIR_NAME), "orphaned-token")
            assertTrue(orphanDir.mkdirs())
            File(orphanDir, "stale-report.json").writeText("{}")

            val testDispatcher = StandardTestDispatcher()
            val prefs = Prefs(InMemorySharedPreferences())
            val reporter =
                AutoBugReporter(
                    context = null,
                    prefs = prefs,
                    reportsDir = reportsDir,
                    installDefaultHandler = false,
                    ioDispatcher = testDispatcher,
                )
            testDispatcher.scheduler.advanceUntilIdle()

            assertTrue(reporter.reports.value.isEmpty())
            assertEquals("{}", File(orphanDir, "stale-report.json").readText())
        } finally {
            val _ = reportsDir.deleteRecursively()
        }
    }

    @Test
    fun aggressiveTrimMemoryPreservesUndoStagingAndRestore() {
        val reportsDir = Files.createTempDirectory("bug-reporter-trim-staging-test").toFile()
        try {
            val testDispatcher = StandardTestDispatcher()
            val prefs = Prefs(InMemorySharedPreferences())
            val reporter =
                AutoBugReporter(
                    context = null,
                    prefs = prefs,
                    reportsDir = reportsDir,
                    installDefaultHandler = false,
                    ioDispatcher = testDispatcher,
                )
            testDispatcher.scheduler.advanceUntilIdle()
            val _ =
                reporter.captureException(
                    throwable = IllegalStateException("Trimmed failure"),
                    title = "Trimmed",
                    syncToDisk = true,
                )

            runTest(testDispatcher) {
                val handle = reporter.clearAllForUndoAsync()
                val stagingRoot = File(reportsDir, AutoBugReporter.UNDO_STAGING_DIR_NAME)
                assertTrue(File(stagingRoot, handle.token).isDirectory)

                reporter.trimMemory(MemoryTrimTier.AGGRESSIVE)
                reporter.awaitPendingDiskWork()
                assertTrue("AGGRESSIVE trimMemory must retain .undo_staging", stagingRoot.exists())

                assertTrue(reporter.restoreClearedReportsAsync(handle))
                assertEquals(1, reporter.reports.value.size)
            }
        } finally {
            val _ = reportsDir.deleteRecursively()
        }
    }

    @Test
    fun reclaimBytesPreservesUndoStagingAndActiveReports() {
        val reportsDir = Files.createTempDirectory("bug-reporter-reclaim-staging-test").toFile()
        try {
            val testDispatcher = StandardTestDispatcher()
            val prefs = Prefs(InMemorySharedPreferences())
            val reporter =
                AutoBugReporter(
                    context = null,
                    prefs = prefs,
                    reportsDir = reportsDir,
                    installDefaultHandler = false,
                    ioDispatcher = testDispatcher,
                )
            testDispatcher.scheduler.advanceUntilIdle()
            val _ =
                reporter.captureException(
                    throwable = IllegalStateException("Staged failure"),
                    title = "Staged report",
                    syncToDisk = true,
                )

            runTest(testDispatcher) {
                val handle = reporter.clearAllForUndoAsync()
                val activeReport =
                    reporter.captureException(
                        throwable = IllegalArgumentException("Active failure"),
                        title = "Active report",
                        syncToDisk = true,
                    )!!
                val stagingRoot = File(reportsDir, AutoBugReporter.UNDO_STAGING_DIR_NAME)
                assertTrue(File(stagingRoot, handle.token).isDirectory)

                val reclaimed = reporter.reclaimBytes(1L)
                assertEquals("No reclaimable report bytes", 0L, reclaimed.bytesFreed)
                assertTrue("reclaimBytes must retain .undo_staging", stagingRoot.exists())
                assertTrue("Active report JSON must remain intact", File(reportsDir, "${activeReport.id}.json").isFile)
                assertEquals(listOf(activeReport.id), reporter.reports.value.map { it.id })

                assertTrue(reporter.restoreClearedReportsAsync(handle))
                assertEquals(2, reporter.reports.value.size)
                assertNotNull(reporter.reports.value.firstOrNull { it.id == activeReport.id })
            }
        } finally {
            val _ = reportsDir.deleteRecursively()
        }
    }

    @Test
    fun restoreClearedReportsDoesNotOverwriteNewerReportFiles() {
        val reportsDir = Files.createTempDirectory("bug-reporter-no-overwrite-test").toFile()
        try {
            val testDispatcher = StandardTestDispatcher()
            val prefs = Prefs(InMemorySharedPreferences())
            val reporter =
                AutoBugReporter(
                    context = null,
                    prefs = prefs,
                    reportsDir = reportsDir,
                    installDefaultHandler = false,
                    ioDispatcher = testDispatcher,
                )
            testDispatcher.scheduler.advanceUntilIdle()
            val original =
                reporter.captureException(
                    throwable = IllegalStateException("Original failure"),
                    title = "Original",
                    syncToDisk = true,
                )!!

            runTest(testDispatcher) {
                val handle = reporter.clearAllForUndoAsync()
                val newer =
                    reporter.captureException(
                        throwable = IllegalArgumentException("Newer crash"),
                        severity = BugReportSeverity.FATAL_CRASH,
                        title = "Newer crash",
                        syncToDisk = true,
                    )!!
                // Simulate a newer file with the same name as a staged file.
                val collidingFile = File(reportsDir, "${original.id}.snapshot.jpg")
                val stagingDir = File(File(reportsDir, AutoBugReporter.UNDO_STAGING_DIR_NAME), handle.token)
                File(stagingDir, collidingFile.name).writeText("stale-bytes")
                collidingFile.writeText("newer-bytes")

                assertFalse(reporter.restoreClearedReportsAsync(handle))
                assertEquals("newer-bytes", collidingFile.readText())
                assertEquals("stale-bytes", File(stagingDir, collidingFile.name).readText())
                reporter.discardUndoClear(handle)
                reporter.awaitPendingDiskWork()
                assertEquals("stale-bytes", File(stagingDir, collidingFile.name).readText())
                assertNotNull(reporter.reports.value.firstOrNull { it.id == original.id })
                assertNotNull(reporter.reports.value.firstOrNull { it.id == newer.id })
                assertEquals(newer.id, reporter.pendingCrashPrompt.value?.id)
            }
        } finally {
            val _ = reportsDir.deleteRecursively()
        }
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)

        override fun getString(
            key: String?,
            defValue: String?,
        ): String? = (data[key] as? String) ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(
            key: String?,
            defValues: MutableSet<String>?,
        ): MutableSet<String>? = (data[key] as? Set<String>)?.toMutableSet() ?: defValues

        override fun getInt(
            key: String?,
            defValue: Int,
        ): Int = (data[key] as? Int) ?: defValue

        override fun getLong(
            key: String?,
            defValue: Long,
        ): Long = (data[key] as? Long) ?: defValue

        override fun getFloat(
            key: String?,
            defValue: Float,
        ): Float = (data[key] as? Float) ?: defValue

        override fun getBoolean(
            key: String?,
            defValue: Boolean,
        ): Boolean = (data[key] as? Boolean) ?: defValue

        override fun contains(key: String?): Boolean = data.containsKey(key)

        override fun edit(): SharedPreferences.Editor = EditorImpl(data)

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        private class EditorImpl(
            private val target: LinkedHashMap<String, Any?>,
        ) : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private var clearAll = false

            override fun putString(
                key: String?,
                value: String?,
            ) = apply { if (key != null) pending[key] = value }

            override fun putStringSet(
                key: String?,
                values: MutableSet<String>?,
            ) = apply {
                if (key !=
                    null
                ) {
                    pending[key] = values?.toSet()
                }
            }

            override fun putInt(
                key: String?,
                value: Int,
            ) = apply { if (key != null) pending[key] = value }

            override fun putLong(
                key: String?,
                value: Long,
            ) = apply { if (key != null) pending[key] = value }

            override fun putFloat(
                key: String?,
                value: Float,
            ) = apply { if (key != null) pending[key] = value }

            override fun putBoolean(
                key: String?,
                value: Boolean,
            ) = apply { if (key != null) pending[key] = value }

            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }

            override fun clear() = apply { clearAll = true }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) target.clear()
                for ((k, v) in pending) {
                    if (v == null) target.remove(k) else target[k] = v
                }
            }
        }
    }
}
