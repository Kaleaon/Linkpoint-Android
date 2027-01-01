package app.linkpoint.viewer

import android.content.ContentResolver
import android.content.Intent
import androidx.core.net.toUri
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.hasNotificationToneReference
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shared reference-counting releaser for app-wide persisted SAF read URI grants across
 * notification tones, active Undo rollback snapshots, session-scoped Local Meshes,
 * and the LSL local `#include` folder.
 *
 * Releases a persisted `content://` read grant only when no active feature still references
 * the URI and `ContentResolver.persistedUriPermissions` currently holds a matching read grant.
 */
internal class SafUriGrantReleaser(
    private val host: ViewerHost,
) {
    private val rollbackHoldLock = Any()
    private val rollbackToneHolds = IdentityHashMap<Any, Set<String>>()
    private val startupReconciliationScheduled = AtomicBoolean(false)

    @Volatile
    internal var startupReconciliationJob: Job? = null
        private set

    /**
     * Schedules a one-shot background sweep of orphaned read-only SAF grants on
     * [ViewerHost.persistenceIoDispatcher] so startup and login are never blocked.
     */
    fun scheduleStartupReconciliation() {
        if (!startupReconciliationScheduled.compareAndSet(false, true)) return
        startupReconciliationJob = host.scope.launch(host.persistenceIoDispatcher) {
            val _ = reconcileOrphanedReadGrants()
        }
    }

    /**
     * Sweeps [ContentResolver.persistedUriPermissions] for orphaned read-only `content://` grants
     * (such as Local Mesh grants leaked across process death) and releases each grant that is no
     * longer referenced by any active feature.
     *
     * Never releases grants with write permission (`isWritePermission == true`), never modifies
     * [Prefs] or LSL folder state, and catches [SecurityException] / [IllegalArgumentException]
     * per URI so one failure does not abort the sweep.
     *
     * Returns the number of orphaned read grants successfully released.
     */
    fun reconcileOrphanedReadGrants(): Int {
        val resolver = host.app.contentResolver
        val permissions = try {
            resolver.persistedUriPermissions.toList()
        } catch (_: SecurityException) {
            return 0
        } catch (_: IllegalArgumentException) {
            return 0
        }

        var releasedCount = 0
        val attemptedUris = HashSet<String>()
        for (perm in permissions) {
            if (!perm.isReadPermission || perm.isWritePermission) continue
            val uri = perm.uri
            val cleanUri = normalizeContentUri(uri.toString()) ?: continue
            if (!attemptedUris.add(cleanUri)) continue
            if (isStillReferenced(cleanUri)) continue

            val released = try {
                resolver.releasePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
                true
            } catch (_: SecurityException) {
                false
            } catch (_: IllegalArgumentException) {
                false
            }
            if (released) {
                releasedCount++
            }
        }
        return releasedCount
    }

    /**
     * Retains all normalized `content://` URIs in [uris] under [token] until the matching
     * rollback is restored or finalized.
     */
    fun registerRollbackHold(token: Any, uris: Collection<String>) {
        val normalized = uris.mapNotNull(::normalizeContentUri).toSet()
        if (normalized.isEmpty()) return
        synchronized(rollbackHoldLock) {
            rollbackToneHolds[token] = normalized
        }
    }

    /** Removes any active rollback hold for [token] and returns the URIs it held. */
    fun clearRollbackHold(token: Any): Set<String> = synchronized(rollbackHoldLock) {
        rollbackToneHolds.remove(token).orEmpty()
    }

    /**
     * Removes any active rollback hold for [token] and releases each previously held URI
     * that is no longer referenced by any active feature or other rollback hold.
     */
    fun releaseRollbackHold(token: Any) {
        val heldUris = clearRollbackHold(token)
        for (uri in heldUris) {
            val _ = releaseIfUnreferenced(uri)
        }
    }

    /**
     * Releases the persisted SAF read grant for [uriString] if it is a `content://` URI,
     * is not referenced by any active tone slot, rollback hold, active Local Mesh entry, or
     * LSL include folder, and currently has a persisted read grant in
     * [ContentResolver.persistedUriPermissions].
     *
     * Returns `true` if `releasePersistableUriPermission` was called and succeeded, `false` otherwise.
     */
    fun releaseIfUnreferenced(uriString: String?): Boolean {
        val cleanUri = normalizeContentUri(uriString) ?: return false
        val uri = runCatching { cleanUri.toUri() }.getOrNull() ?: return false
        if (isStillReferenced(cleanUri)) return false

        val resolver = host.app.contentResolver
        val hasReadGrant = runCatching {
            resolver.persistedUriPermissions.any { perm ->
                perm.uri == uri && perm.isReadPermission
            }
        }.getOrDefault(false)
        if (!hasReadGrant) return false

        return try {
            resolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    /**
     * Returns `true` if [cleanUri] is still referenced by any active feature.
     *
     * Every future feature that calls [ContentResolver.takePersistableUriPermission] for durable
     * read access must register its ownership check here so startup reconciliation retains its grant.
     */
    internal fun isStillReferenced(cleanUri: String): Boolean {
        if (hasToneReference(cleanUri)) return true
        if (hasRollbackHoldReference(cleanUri)) return true
        if (hasLocalMeshReference(cleanUri)) return true
        if (hasLslIncludeFolderReference(cleanUri)) return true
        return false
    }

    private fun normalizeContentUri(uriString: String?): String? {
        val cleanUri = uriString?.trim()?.takeIf(String::isNotEmpty) ?: return null
        if (Prefs.isSilentNotificationTone(cleanUri)) return null
        val uri = runCatching { cleanUri.toUri() }.getOrNull() ?: return null
        if (!uri.scheme.equals(ContentResolver.SCHEME_CONTENT, ignoreCase = true)) return null
        return cleanUri
    }

    private fun hasRollbackHoldReference(cleanUri: String): Boolean = synchronized(rollbackHoldLock) {
        rollbackToneHolds.values.any { cleanUri in it }
    }

    private fun hasToneReference(cleanUri: String): Boolean {
        if (host.notificationToneUris.value.values.any { it?.trim() == cleanUri }) return true
        if (host.savedAccounts.value.any { it.notificationToneUri?.trim() == cleanUri }) return true
        if (host.incomingVoiceCallRingtoneUri.value?.trim() == cleanUri) return true
        if (host.missedVoiceCallToneUri.value?.trim() == cleanUri) return true
        if (host.appUpdatesToneUri.value?.trim() == cleanUri) return true
        return host.prefs.hasNotificationToneReference(cleanUri)
    }

    private fun hasLocalMeshReference(cleanUri: String): Boolean = host.session.localMeshes.activeEntries.value.any { entry ->
        entry.sourceUri?.trim() == cleanUri
    }

    private fun hasLslIncludeFolderReference(cleanUri: String): Boolean = host.lslPreprocessorConfig.value.localIncludeFolderUri?.trim() == cleanUri
}
