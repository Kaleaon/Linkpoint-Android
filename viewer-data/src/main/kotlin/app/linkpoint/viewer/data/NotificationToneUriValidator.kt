package app.linkpoint.viewer.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.net.toUri
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Shared validator and resolver for custom notification and ringtone [Uri]s.
 *
 * Verifies backing stream readability via [ContentResolver.openAssetFileDescriptor] so deleted
 * files, revoked permissions, or malformed URIs fall back to the default system tone instead of
 * producing silent alerts. Under Scoped Storage (Android 10+), external [MediaStore] audio URIs
 * and [RingtoneManager] default URIs that throw [SecurityException] on direct app-process opens
 * are verified via system-delegated [RingtoneManager] and non-opening metadata checks without
 * requiring `READ_EXTERNAL_STORAGE` or `READ_MEDIA_AUDIO`.
 */
object NotificationToneUriValidator {
    private val SUPPORTED_SCHEMES = setOf(
        ContentResolver.SCHEME_CONTENT,
        ContentResolver.SCHEME_FILE,
        ContentResolver.SCHEME_ANDROID_RESOURCE,
    )

    private const val UNKNOWN_TITLE_PROBE_URI = "content://app.linkpoint.invalid.ringtone/0"
    private const val MIME_APPLICATION_OGG = "application/ogg"

    /**
     * Returns `true` when [uri] uses a supported local/content scheme (`content://`, `file://`,
     * or `android.resource://`) and either:
     * 1. Can be opened for reading via [ContentResolver.openAssetFileDescriptor], or
     * 2. Throws [SecurityException] for a [MediaStore] audio item URI or [RingtoneManager]
     *    default URI and resolves to an existing ringtone via system-delegated checks.
     *
     * Closes any opened [android.content.res.AssetFileDescriptor] immediately inside a `use` block.
     */
    fun isReadable(
        context: Context,
        uri: Uri,
    ): Boolean = isReadable(
        context = context,
        uri = uri,
        systemRingtoneResolver = ::resolveSystemDelegatedTone,
    )

    internal fun isReadable(
        context: Context,
        uri: Uri,
        systemRingtoneResolver: (Context, Uri) -> Boolean,
    ): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme !in SUPPORTED_SCHEMES) return false
        return try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (_: SecurityException) {
            if (isSystemDelegatedToneUri(uri)) {
                systemRingtoneResolver(context, uri)
            } else {
                false
            }
        } catch (_: FileNotFoundException) {
            false
        } catch (_: IOException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    internal fun isSystemDelegatedToneUri(uri: Uri): Boolean {
        if (!uri.scheme.equals(ContentResolver.SCHEME_CONTENT, ignoreCase = true)) return false
        if (runCatching { RingtoneManager.isDefault(uri) }.getOrDefault(false)) return true
        return isMediaStoreAudioUri(uri)
    }

    internal fun isMediaStoreAudioUri(uri: Uri): Boolean {
        if (!uri.scheme.equals(ContentResolver.SCHEME_CONTENT, ignoreCase = true)) return false
        if (!isMediaStoreAuthority(uri.authority)) return false
        val segments = uri.pathSegments ?: return false
        if (segments.size != 4) return false
        val volume = segments[0]
        if (volume.isBlank()) return false
        if (!segments[1].equals("audio", ignoreCase = true)) return false
        if (!segments[2].equals("media", ignoreCase = true)) return false
        val itemId = segments[3].toLongOrNull() ?: return false
        return itemId >= 0L
    }

    internal fun resolveSystemDelegatedTone(
        context: Context,
        uri: Uri,
    ): Boolean = resolveSystemDelegatedTone(context, uri, ::resolveRingtoneTitle)

    internal fun resolveSystemDelegatedTone(
        context: Context,
        uri: Uri,
        ringtoneTitle: (Context, Uri) -> String?,
    ): Boolean {
        if (runCatching { RingtoneManager.isDefault(uri) }.getOrDefault(false)) {
            return true
        }
        val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        if (mimeType != null && !isAudioMimeType(mimeType)) {
            return false
        }
        if (hasAccessibleMediaStoreRow(context, uri)) return true
        val title = ringtoneTitle(context, uri)?.trim()
        // MIME lookup may classify an audio item URI even when its row is missing.
        // Only a real row or a positively resolved delegated title can validate it.
        return !title.isNullOrEmpty() && !isUnknownRingtoneTitle(context, title)
    }

    private fun resolveRingtoneTitle(context: Context, uri: Uri): String? = runCatching {
        RingtoneManager.getRingtone(context, uri)?.getTitle(context)
    }.getOrNull()

    private fun hasAccessibleMediaStoreRow(
        context: Context,
        uri: Uri,
    ): Boolean = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(MediaStore.MediaColumns._ID),
            null,
            null,
            null,
        )?.use { cursor -> cursor.moveToFirst() } ?: false
    }.getOrDefault(false)

    private fun isMediaStoreAuthority(authority: String?): Boolean {
        if (authority.isNullOrEmpty()) return false
        if (authority.equals(MediaStore.AUTHORITY, ignoreCase = true)) return true
        val atIndex = authority.indexOf('@')
        if (atIndex <= 0) return false
        val userIdPrefix = authority.substring(0, atIndex)
        val baseAuthority = authority.substring(atIndex + 1)
        return userIdPrefix.all(Char::isDigit) &&
            baseAuthority.equals(MediaStore.AUTHORITY, ignoreCase = true)
    }

    private fun isAudioMimeType(mimeType: String): Boolean = mimeType.startsWith("audio/", ignoreCase = true) ||
        mimeType.equals(MIME_APPLICATION_OGG, ignoreCase = true) ||
        mimeType.equals(MediaStore.Audio.Media.ENTRY_CONTENT_TYPE, ignoreCase = true)

    private fun isUnknownRingtoneTitle(
        context: Context,
        title: String,
    ): Boolean {
        val unknownTitle = runCatching {
            RingtoneManager.getRingtone(context, UNKNOWN_TITLE_PROBE_URI.toUri())
                ?.getTitle(context)
                ?.trim()
        }.getOrNull()
        return !unknownTitle.isNullOrEmpty() && title.equals(unknownTitle, ignoreCase = true)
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
        SafReadGrantOwnership.process.retainForOtherConsumer(uri.toString())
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
