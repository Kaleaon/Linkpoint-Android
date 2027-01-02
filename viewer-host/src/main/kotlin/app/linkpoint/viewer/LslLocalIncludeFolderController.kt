package app.linkpoint.viewer

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import app.linkpoint.core.script.ScriptEditorTypography
import app.linkpoint.viewer.data.LslFolderCommit
import app.linkpoint.viewer.data.LslFolderPersistenceUncertainException
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SafReadGrantOwnership
import app.linkpoint.viewer.data.commitLslLocalIncludeFolderUri
import app.linkpoint.viewer.data.hasNotificationToneReference
import app.linkpoint.viewer.data.loadLslPreprocessorConfig
import app.linkpoint.viewer.data.loadScriptEditorFontSizeSp
import app.linkpoint.viewer.data.saveLslPreprocessorConfig
import app.linkpoint.viewer.data.saveScriptEditorFontSizeSp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/** Owns the app-wide SAF read grant lease for local LSL preprocessing. */
internal class LslLocalIncludeFolderController(
    private val app: Context,
    private val prefs: Prefs,
) {
    private val mutableConfig = MutableStateFlow(prefs.loadLslPreprocessorConfig())
    val lslPreprocessorConfig = mutableConfig.asStateFlow()
    private val mutableScriptEditorFontSizeSp = MutableStateFlow(prefs.loadScriptEditorFontSizeSp())
    val scriptEditorFontSizeSp = mutableScriptEditorFontSizeSp.asStateFlow()
    private val lslFolderSelectionLock = Any()

    // Restored Activity picker state must not validate after a new process/controller is created.
    private var lslFolderSelectionVersion = UUID.randomUUID().mostSignificantBits

    fun captureLslFolderSelectionVersion(): Long = synchronized(lslFolderSelectionLock) { lslFolderSelectionVersion }

    fun setScriptEditorFontSizeSp(sizeSp: Int) = synchronized(lslFolderSelectionLock) {
        val clamped = ScriptEditorTypography.clampFontSizeSp(sizeSp)
        if (clamped == mutableScriptEditorFontSizeSp.value) return@synchronized
        prefs.saveScriptEditorFontSizeSp(clamped)
        mutableScriptEditorFontSizeSp.value = clamped
    }

    fun updateLslPreprocessorConfig(
        transform: (app.linkpoint.core.lsl.LslPreprocessorConfig) -> app.linkpoint.core.lsl.LslPreprocessorConfig,
    ) = synchronized(lslFolderSelectionLock) {
        val previous = lslPreprocessorConfig.value
        val next = transform(previous).sanitized()
        if (next == previous) return@synchronized
        prefs.saveLslPreprocessorConfig(next)
        if (next.localIncludeFolderUri != previous.localIncludeFolderUri) lslFolderSelectionVersion++
        mutableConfig.value = next
    }

    /** Settings restore/reset must invalidate a pending picker, not revoke a rollback's grant. */
    internal fun reloadLslPreprocessorConfigFromPrefs() = synchronized(lslFolderSelectionLock) {
        lslFolderSelectionVersion++
        mutableConfig.value = prefs.loadLslPreprocessorConfig()
        mutableScriptEditorFontSizeSp.value = prefs.loadScriptEditorFontSizeSp()
    }

    internal var takePersistableSafUriPermission: (android.net.Uri, Int) -> Unit = { uri, flags ->
        app.contentResolver.takePersistableUriPermission(uri, flags)
    }

    internal var commitLslIncludeFolderUri: (String?) -> LslFolderCommit = prefs::commitLslLocalIncludeFolderUri

    private fun persistedSafGrant(uri: android.net.Uri): SafReadGrantOwnership.Grant? = app.contentResolver.persistedUriPermissions.firstOrNull { it.uri == uri }?.let {
        SafReadGrantOwnership.Grant(it.isReadPermission, it.isWritePermission, it.persistedTime)
    }

    private fun releaseExclusiveLslReadGrant(uriString: String) {
        val uri = uriString.toUri()
        val _ = runCatching {
            SafReadGrantOwnership.process.releaseLslIfExclusive(
                uri = uriString,
                inspect = { persistedSafGrant(uri) },
                isShared = { prefs.hasNotificationToneReference(uriString) },
                releaseRead = { app.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) },
            )
        }
    }

    fun setLslLocalIncludeFolder(
        treeUri: android.net.Uri,
        expectedSelectionVersion: Long = captureLslFolderSelectionVersion(),
        expectedFolderUri: String? = lslPreprocessorConfig.value.localIncludeFolderUri,
    ): Result<Unit> = synchronized(lslFolderSelectionLock) {
        if (expectedSelectionVersion != lslFolderSelectionVersion || expectedFolderUri != lslPreprocessorConfig.value.localIncludeFolderUri) {
            return@synchronized Result.failure(IllegalStateException("Local include folder selection changed; choose again"))
        }
        if (treeUri.scheme != "content" || !android.provider.DocumentsContract.isTreeUri(treeUri)) {
            return@synchronized Result.failure(IllegalArgumentException("Local include folder requires a document tree"))
        }
        val previous = lslPreprocessorConfig.value
        val previousUriStr = previous.localIncludeFolderUri
        val nextUriStr = treeUri.toString()
        val acquisition = try {
            SafReadGrantOwnership.process.ensureLslReadGrant(
                uri = nextUriStr,
                inspect = { persistedSafGrant(treeUri) },
                takeRead = { takePersistableSafUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION) },
            )
        } catch (_: SecurityException) {
            SafReadGrantOwnership.Acquisition.MISSING
        } catch (_: IllegalArgumentException) {
            SafReadGrantOwnership.Acquisition.MISSING
        }
        if (acquisition == SafReadGrantOwnership.Acquisition.MISSING) {
            return@synchronized Result.failure(SecurityException("Could not persist read access to the selected local include folder"))
        }
        if (previousUriStr != nextUriStr) {
            val commit = commitLslIncludeFolderUri(nextUriStr)
            if (commit != LslFolderCommit.SAVED) {
                // Release the attempted grant only when the prior setting is durably restored.
                // If storage failed twice, either URI might survive restart: preserve both grants.
                if (commit == LslFolderCommit.RESTORED && acquisition == SafReadGrantOwnership.Acquisition.NEW_EXCLUSIVE) {
                    releaseExclusiveLslReadGrant(nextUriStr)
                }
                val error = if (commit == LslFolderCommit.UNCERTAIN) {
                    LslFolderPersistenceUncertainException()
                } else {
                    IllegalStateException("Could not save the local include folder setting")
                }
                return@synchronized Result.failure(error)
            }
            mutableConfig.value = previous.copy(localIncludeFolderUri = nextUriStr)
            previousUriStr?.let(::releaseExclusiveLslReadGrant)
        }
        lslFolderSelectionVersion++
        Result.success(Unit)
    }

    fun clearLslLocalIncludeFolder(): Result<Unit> = synchronized(lslFolderSelectionLock) {
        val previous = lslPreprocessorConfig.value
        val previousUriStr = previous.localIncludeFolderUri
        if (previousUriStr != null) {
            val commit = commitLslIncludeFolderUri(null)
            if (commit != LslFolderCommit.SAVED) {
                val error = if (commit == LslFolderCommit.UNCERTAIN) {
                    LslFolderPersistenceUncertainException()
                } else {
                    IllegalStateException("Could not clear the local include folder setting")
                }
                return@synchronized Result.failure(error)
            }
            mutableConfig.value = previous.copy(localIncludeFolderUri = null)
            releaseExclusiveLslReadGrant(previousUriStr)
        }
        lslFolderSelectionVersion++
        Result.success(Unit)
    }

    fun hasPersistedLslIncludeFolderPermission(
        uriString: String? = lslPreprocessorConfig.value.localIncludeFolderUri,
    ): Boolean {
        val cleanUri = uriString?.takeIf(String::isNotBlank) ?: return false
        val treeUri = runCatching { cleanUri.toUri() }.getOrNull() ?: return false
        return runCatching { persistedSafGrant(treeUri)?.readable == true }.getOrDefault(false)
    }

    internal fun readSafLslInclude(
        includeName: String,
        expectedFolderUri: String? = lslPreprocessorConfig.value.localIncludeFolderUri,
    ): String? {
        val selectionVersion = captureLslFolderSelectionVersion()
        fun checkCurrentFolder() {
            if (selectionVersion != captureLslFolderSelectionVersion() || expectedFolderUri != lslPreprocessorConfig.value.localIncludeFolderUri) {
                throw SecurityException("Local #include folder changed; retry preprocessing")
            }
        }
        checkCurrentFolder()
        val treeUriStr = expectedFolderUri?.takeIf(String::isNotBlank) ?: return null
        val treeUri = runCatching { treeUriStr.toUri() }.getOrNull() ?: return null
        val segments = includeName.trim().replace('\\', '/').trimStart('/').split('/').filter(String::isNotEmpty)
        if (segments.isEmpty()) return null
        val cr = app.contentResolver
        if (!hasPersistedLslIncludeFolderPermission(treeUriStr)) {
            throw SecurityException("Read access to the local #include folder is missing or revoked; choose the folder again or clear it")
        }
        var currentDocId = runCatching {
            android.provider.DocumentsContract.getTreeDocumentId(treeUri)
        }.getOrNull() ?: return null

        val leafName = segments.last()
        val leafCandidates = buildSet {
            val _ = add(leafName)
            if (leafName.endsWith(".lsl", ignoreCase = true)) {
                val _ = add(leafName.dropLast(4))
            } else {
                val _ = add("$leafName.lsl")
            }
        }

        for ((index, segment) in segments.withIndex()) {
            val isLast = index == segments.lastIndex
            val childrenUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, currentDocId)
            val projection = arrayOf(
                android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE,
            )
            var matchedDocId: String? = null
            try {
                cr.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val docId = cursor.getString(0) ?: continue
                        val displayName = cursor.getString(1) ?: continue
                        val mimeType = cursor.getString(2) ?: ""
                        val isDir = mimeType == android.provider.DocumentsContract.Document.MIME_TYPE_DIR
                        if (!isLast) {
                            if (isDir && displayName.equals(segment, ignoreCase = true)) {
                                matchedDocId = docId
                                break
                            }
                        } else if (!isDir) {
                            if (displayName == leafName) {
                                matchedDocId = docId
                                break
                            }
                            if (matchedDocId == null && leafCandidates.any { it.equals(displayName, ignoreCase = true) }) {
                                matchedDocId = docId
                            }
                        }
                    }
                }
            } catch (_: SecurityException) {
                throw SecurityException("Read access to the local #include folder is missing or revoked; choose the folder again or clear it")
            } catch (_: Exception) {
                // Non-security query errors fall through to return null.
            }
            checkCurrentFolder()
            currentDocId = matchedDocId ?: return null
        }

        val docUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, currentDocId)
        val contents = try {
            cr.openInputStream(docUri)?.use { stream ->
                stream.bufferedReader(Charsets.UTF_8).readText()
            }
        } catch (_: SecurityException) {
            throw SecurityException("Read access to the local #include folder is missing or revoked; choose the folder again or clear it")
        } catch (_: Exception) {
            null
        }
        checkCurrentFolder()
        return contents
    }
}
