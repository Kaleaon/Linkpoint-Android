package app.linkpoint.viewer.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings
import androidx.core.net.toUri
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Shared validator and resolver for custom notification and ringtone [Uri]s.
 *
 * Verifies backing stream readability via [ContentResolver.openAssetFileDescriptor] so deleted
 * files, revoked permissions, or malformed URIs fall back to the default system tone instead of
 * producing silent alerts.
 */
object NotificationToneUriValidator {
    private val SUPPORTED_SCHEMES = setOf(
        ContentResolver.SCHEME_CONTENT,
        ContentResolver.SCHEME_FILE,
        ContentResolver.SCHEME_ANDROID_RESOURCE,
    )

    /**
     * Returns `true` when [uri] uses a supported local/content scheme (`content://`, `file://`,
     * or `android.resource://`) and can be opened for reading via
     * [ContentResolver.openAssetFileDescriptor].
     *
     * Closes the opened [android.content.res.AssetFileDescriptor] immediately inside a `use` block.
     */
    fun isReadable(
        context: Context,
        uri: Uri,
    ): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme !in SUPPORTED_SCHEMES) return false
        return try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (_: SecurityException) {
            false
        } catch (_: FileNotFoundException) {
            false
        } catch (_: IOException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    /**
     * Resolves a stored tri-state [toneUri] (`null`/blank = default, [Prefs.NOTIFICATION_TONE_SILENT]
     * = `null` silent sound, or custom URI) to a playable [Uri], falling back to [defaultUriProvider]
     * (or [fallbackDefaultUri]) when the custom URI is malformed or fails [isReadable].
     *
     * Does not modify persisted preferences on transient storage unmounts.
     */
    fun resolveSoundUri(
        context: Context,
        toneUri: String?,
        ringtoneType: Int = RingtoneManager.TYPE_NOTIFICATION,
        defaultUriProvider: () -> Uri? = {
            runCatching { RingtoneManager.getDefaultUri(ringtoneType) }.getOrNull()
        },
        fallbackDefaultUri: Uri? = defaultFallbackUriFor(ringtoneType),
        readabilityChecker: (Context, Uri) -> Boolean = ::isReadable,
    ): Uri? {
        if (Prefs.isSilentNotificationTone(toneUri)) return null
        val defaultUri = defaultUriProvider() ?: fallbackDefaultUri
        val normalized = Prefs.normalizeNotificationToneUri(toneUri) ?: return defaultUri
        val parsed = runCatching { normalized.toUri() }.getOrNull() ?: return defaultUri
        return if (readabilityChecker(context, parsed)) parsed else defaultUri
    }

    /**
     * Attempts to persist read access for a picked `content://` [uri] via
     * [ContentResolver.takePersistableUriPermission], ignoring [SecurityException] and
     * [IllegalArgumentException] for non-persistable providers.
     *
     * Returns `true` when persistable read permission was taken, `false` otherwise.
     */
    fun takePersistableReadPermission(
        context: Context,
        uri: Uri,
    ): Boolean {
        if (!uri.scheme.equals(ContentResolver.SCHEME_CONTENT, ignoreCase = true)) return false
        return try {
            context.contentResolver.takePersistableUriPermission(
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

    internal fun defaultFallbackUriFor(ringtoneType: Int): Uri = when (ringtoneType) {
        RingtoneManager.TYPE_RINGTONE -> Settings.System.DEFAULT_RINGTONE_URI
        RingtoneManager.TYPE_ALARM -> Settings.System.DEFAULT_ALARM_ALERT_URI
        else -> Settings.System.DEFAULT_NOTIFICATION_URI
    }
}
