package app.linkpoint.viewer.diagnostics

import android.content.SharedPreferences
import app.linkpoint.core.diagnostics.BugReportStatus
import app.linkpoint.viewer.BuildConfig
import app.linkpoint.viewer.data.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

/**
 * Regression checks ensuring bug-report ingest credentials stay scoped to release builds
 * and never leak into debug builds or unit-test runs.
 */
class AutoBugReporterTest {

    @Test
    fun debugBuildLeavesBugReportKeyBlank() {
        assertTrue(
            "BuildConfig.BUG_REPORT_KEY must remain blank in debug and unit-test builds",
            BuildConfig.BUG_REPORT_KEY.isBlank(),
        )
    }

    @Test
    fun defaultAutoBugReporterHasNoConfiguredAppKeyInDebugTests() {
        val reportsDir = Files.createTempDirectory("linkpoint-autobugreporter-key-test").toFile()
        try {
            val reporter = AutoBugReporter(
                context = null,
                prefs = Prefs(InMemorySharedPreferences()),
                reportsDir = reportsDir,
                installDefaultHandler = false,
            )
            assertFalse(
                "Default AutoBugReporter must not carry a live ingest key during debug unit tests",
                reporter.hasConfiguredAppKey,
            )
        } finally {
            reportsDir.deleteRecursively()
        }
    }

    @Test
    fun startupFlushBlockingUploadsPersistedReportBeforeReturning() {
        val reportsDir = Files.createTempDirectory("linkpoint-autobugreporter-flush-test").toFile()
        try {
            val prefs = Prefs(InMemorySharedPreferences()).apply {
                bugUploadEndpoint = "https://example.invalid/report"
            }
            val first = AutoBugReporter(
                context = null,
                prefs = prefs,
                reportsDir = reportsDir,
                installDefaultHandler = false,
            )
            val captured = first.captureException(
                throwable = IllegalStateException("startup boom"),
                title = "ViewerHost init failed",
                syncToDisk = true,
            )
            assertTrue("sync capture must persist a report", captured != null)

            val uploads = AtomicInteger(0)
            val second = AutoBugReporter(
                context = null,
                prefs = prefs,
                reportsDir = reportsDir,
                installDefaultHandler = false,
                appKey = "test-key",
                reportUploader = { _, _, _ ->
                    uploads.incrementAndGet()
                    Thread.sleep(300)
                    200
                },
            )
            val startedMs = System.currentTimeMillis()
            second.flushPendingReportsBlocking(timeoutMs = 5_000)
            val elapsedMs = System.currentTimeMillis() - startedMs
            assertTrue("flush must wait for the in-flight upload", elapsedMs >= 250)
            assertEquals(1, uploads.get())
            assertEquals(
                BugReportStatus.SENT,
                second.reports.value.first { it.id == captured?.id }.status,
            )
        } finally {
            reportsDir.deleteRecursively()
        }
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = (data[key] as? Set<String>)?.toMutableSet() ?: defValues

        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue

        override fun contains(key: String?): Boolean = data.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val staged = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
                if (value == null) {
                    removals += key
                } else {
                    removals -= key
                    staged[key] = value
                }
            }

            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (values == null) {
                    removals += key
                } else {
                    removals -= key
                    staged[key] = values.toSet()
                }
            }

            override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
                removals -= key
                staged[key] = value
            }

            override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
                removals -= key
                staged[key] = value
            }

            override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
                removals -= key
                staged[key] = value
            }

            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
                removals -= key
                staged[key] = value
            }

            override fun remove(key: String): SharedPreferences.Editor = apply {
                staged.remove(key)
                removals += key
            }

            override fun clear(): SharedPreferences.Editor = apply {
                clearAll = true
                staged.clear()
                removals.clear()
            }

            override fun commit(): Boolean {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                data.putAll(staged)
                return true
            }

            override fun apply() {
                commit()
            }
        }

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit
    }
}
