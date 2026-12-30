package app.linkpoint.viewer

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.viewer.data.LslFolderCommit
import app.linkpoint.viewer.data.LslFolderPersistenceUncertainException
import app.linkpoint.viewer.data.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LslLocalIncludeFolderControllerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun clearAllPersistedUriPermissions(app: Application) {
        val cr = app.contentResolver
        for (perm in cr.persistedUriPermissions.toList()) {
            val _ = runCatching {
                cr.releasePersistableUriPermission(perm.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    @Test
    fun readSafLslIncludeThrowsSecurityExceptionWhenRevokedAndReturnsNullWhenFileAbsent() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val controller = LslLocalIncludeFolderController(app, Prefs(app))
        val authority = "app.linkpoint.test.saf.includes"
        val treeUri = "content://$authority/tree/primary%3ALslIncludes".toUri()
        clearAllPersistedUriPermissions(app)
        try {
            // Configured URI without an active persisted grant must throw SecurityException.
            controller.updateLslPreprocessorConfig {
                LslPreprocessorConfig(
                    enabled = true,
                    localIncludeFolderUri = treeUri.toString(),
                )
            }
            val _ = assertThrows(SecurityException::class.java) {
                val _ = controller.readSafLslInclude("missing.lsl")
            }

            // With an active persisted grant and a provider that throws SecurityException on query,
            // readSafLslInclude rethrows SecurityException instead of returning null.
            assertTrue(controller.setLslLocalIncludeFolder(treeUri).isSuccess)
            var throwOnQuery = true
            val provider = object : ContentProvider() {
                override fun onCreate(): Boolean = true
                override fun query(
                    uri: Uri,
                    projection: Array<out String>?,
                    selection: String?,
                    selectionArgs: Array<out String>?,
                    sortOrder: String?,
                ): Cursor {
                    if (throwOnQuery) {
                        throw SecurityException("SAF provider revoked read access")
                    }
                    return MatrixCursor(
                        arrayOf(
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_MIME_TYPE,
                        ),
                    )
                }

                override fun getType(uri: Uri): String? = null
                override fun insert(uri: Uri, values: ContentValues?): Uri? = null
                override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
                override fun update(
                    uri: Uri,
                    values: ContentValues?,
                    selection: String?,
                    selectionArgs: Array<out String>?,
                ): Int = 0
            }
            ShadowContentResolver.registerProviderInternal(authority, provider)

            val _ = assertThrows(SecurityException::class.java) {
                val _ = controller.readSafLslInclude("missing.lsl")
            }

            // When the folder is readable and the file simply does not exist, readSafLslInclude
            // returns null so InventoryLslIncludeResolver falls back to agent inventory.
            throwOnQuery = false
            assertNull(controller.readSafLslInclude("missing.lsl"))
        } finally {
            val _ = controller.clearLslLocalIncludeFolder()
            clearAllPersistedUriPermissions(app)
        }
    }

    @Test
    fun stalePickerAndFailedDurableFolderSaveKeepPreviousSelectionAndGrant() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val controller = LslLocalIncludeFolderController(app, Prefs(app))
        val first = "content://synthetic.saf/tree/first".toUri()
        val next = "content://synthetic.saf/tree/next".toUri()
        val ambiguous = "content://synthetic.saf/tree/ambiguous".toUri()
        val commit = controller.commitLslIncludeFolderUri
        val take = controller.takePersistableSafUriPermission
        clearAllPersistedUriPermissions(app)
        controller.updateLslPreprocessorConfig { LslPreprocessorConfig(enabled = true) }
        try {
            val staleVersion = controller.captureLslFolderSelectionVersion()
            assertTrue(controller.setLslLocalIncludeFolder(first).isSuccess)
            assertTrue(controller.setLslLocalIncludeFolder(next, staleVersion, null).isFailure)
            assertFalse(controller.hasPersistedLslIncludeFolderPermission(next.toString()))
            controller.takePersistableSafUriPermission = { _, _ -> throw SecurityException("denied synthetic provider") }
            assertTrue(controller.setLslLocalIncludeFolder(next).isFailure)
            assertFalse(controller.hasPersistedLslIncludeFolderPermission(next.toString()))
            controller.takePersistableSafUriPermission = { _, _ -> throw IllegalArgumentException("unsupported synthetic provider") }
            assertTrue(controller.setLslLocalIncludeFolder(next).isFailure)
            controller.takePersistableSafUriPermission = take
            val beforeReload = controller.captureLslFolderSelectionVersion()
            controller.reloadLslPreprocessorConfigFromPrefs()
            assertTrue(controller.setLslLocalIncludeFolder(next, beforeReload, first.toString()).isFailure)
            assertFalse(controller.hasPersistedLslIncludeFolderPermission(next.toString()))

            // A saved picker result from an earlier process must not apply to a new controller.
            val restarted = LslLocalIncludeFolderController(app, Prefs(app))
            assertTrue(restarted.setLslLocalIncludeFolder(next, controller.captureLslFolderSelectionVersion(), first.toString()).isFailure)
            assertFalse(controller.hasPersistedLslIncludeFolderPermission(next.toString()))

            controller.commitLslIncludeFolderUri = { LslFolderCommit.RESTORED }
            assertTrue(controller.setLslLocalIncludeFolder(next).isFailure)
            assertFalse(controller.hasPersistedLslIncludeFolderPermission(next.toString()))
            assertTrue(controller.clearLslLocalIncludeFolder().isFailure)
            assertEquals(first.toString(), controller.lslPreprocessorConfig.value.localIncludeFolderUri)
            assertTrue(controller.hasPersistedLslIncludeFolderPermission(first.toString()))

            controller.commitLslIncludeFolderUri = { LslFolderCommit.UNCERTAIN }
            assertTrue(controller.setLslLocalIncludeFolder(ambiguous).exceptionOrNull() is LslFolderPersistenceUncertainException)
            assertTrue(controller.hasPersistedLslIncludeFolderPermission(ambiguous.toString()))
            assertEquals(first.toString(), controller.lslPreprocessorConfig.value.localIncludeFolderUri)
        } finally {
            controller.commitLslIncludeFolderUri = commit
            controller.takePersistableSafUriPermission = take
            val _ = controller.clearLslLocalIncludeFolder()
            clearAllPersistedUriPermissions(app)
        }
    }

    @Test
    fun stalePreprocessingFolderFailsClosedWithoutLeakingUriIntoDiagnostic() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val controller = LslLocalIncludeFolderController(app, Prefs(app))
        val first = "content://synthetic.saf/tree/original".toUri()
        val next = "content://synthetic.saf/tree/replacement".toUri()
        clearAllPersistedUriPermissions(app)
        controller.updateLslPreprocessorConfig { LslPreprocessorConfig(enabled = true) }
        try {
            assertTrue(controller.setLslLocalIncludeFolder(first).isSuccess)
            assertTrue(controller.setLslLocalIncludeFolder(next).isSuccess)
            val stale = assertThrows(SecurityException::class.java) {
                val _ = controller.readSafLslInclude("absent.lsl", first.toString())
            }
            assertFalse(stale.message.orEmpty().contains(first.toString()))
            assertFalse(stale.message.orEmpty().contains(next.toString()))
            assertTrue(stale.message.orEmpty().contains("retry preprocessing"))
        } finally {
            val _ = controller.clearLslLocalIncludeFolder()
            clearAllPersistedUriPermissions(app)
        }
    }
}
