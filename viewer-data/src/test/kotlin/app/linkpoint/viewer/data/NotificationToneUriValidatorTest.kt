package app.linkpoint.viewer.data

import android.app.Application
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.media.RingtoneManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class NotificationToneUriValidatorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    private fun contextWithResolver(resolver: ContentResolver): Context = object : ContextWrapper(app) {
        override fun getContentResolver(): ContentResolver = resolver
    }

    private fun createTempToneFile(name: String): File {
        val file = File(app.cacheDir, name)
        file.writeBytes(byteArrayOf(0x4F, 0x67, 0x67, 0x53))
        return file
    }

    private fun registerProvider(
        authority: String,
        queryHandler: (Uri) -> Cursor? = { null },
        typeHandler: (Uri) -> String? = { "audio/ogg" },
        openAssetHandler: (Uri, String) -> AssetFileDescriptor?,
    ) {
        val provider = FakeToneContentProvider(openAssetHandler, queryHandler, typeHandler)
        provider.attachInfo(app, ProviderInfo().apply { this.authority = authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
    }

    private fun titleCursor(title: String): Cursor = MatrixCursor(arrayOf(MediaStore.Audio.Media.TITLE)).apply {
        addRow(arrayOf(title))
    }

    private class FakeToneContentProvider(
        private val openAssetHandler: (Uri, String) -> AssetFileDescriptor?,
        private val queryHandler: (Uri) -> Cursor? = { null },
        private val typeHandler: (Uri) -> String? = { "audio/ogg" },
    ) : ContentProvider() {
        override fun onCreate(): Boolean = true
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = queryHandler(uri)

        override fun getType(uri: Uri): String? = typeHandler(uri)
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? = openAssetHandler(uri, mode)
    }

    @Test
    fun readableFileUriIsAcceptedAndDeletedFileUriFallsBackToDefault() {
        val file = createTempToneFile("validator_readable_tone.ogg")
        try {
            val fileUri = Uri.fromFile(file)
            assertTrue(NotificationToneUriValidator.isReadable(app, fileUri))
            assertEquals(
                fileUri,
                NotificationToneUriValidator.resolveSoundUri(
                    context = app,
                    toneUri = fileUri.toString(),
                    defaultUriProvider = { Settings.System.DEFAULT_NOTIFICATION_URI },
                ),
            )

            val _ = file.delete()
            assertFalse(NotificationToneUriValidator.isReadable(app, fileUri))
            assertEquals(
                Settings.System.DEFAULT_NOTIFICATION_URI,
                NotificationToneUriValidator.resolveSoundUri(
                    context = app,
                    toneUri = fileUri.toString(),
                    defaultUriProvider = { Settings.System.DEFAULT_NOTIFICATION_URI },
                ),
            )
        } finally {
            val _ = file.delete()
        }
    }

    @Test
    fun readableContentUriClosesAssetFileDescriptorImmediately() {
        val file = createTempToneFile("validator_afd_close.ogg")
        val authority = "app.linkpoint.test.tones.afdclose"
        val contentUri = "content://$authority/valid".toUri()
        val closeCount = AtomicInteger(0)
        val lastOpened = AtomicBoolean(false)
        registerProvider(authority) { uri, mode ->
            assertEquals("r", mode)
            if (uri != contentUri) return@registerProvider null
            lastOpened.set(true)
            val realPfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val trackedPfd = object : ParcelFileDescriptor(realPfd) {
                override fun close() {
                    val _ = closeCount.incrementAndGet()
                    super.close()
                }
            }
            AssetFileDescriptor(trackedPfd, 0L, AssetFileDescriptor.UNKNOWN_LENGTH)
        }
        try {
            assertTrue(NotificationToneUriValidator.isReadable(app, contentUri))
            assertTrue(lastOpened.get())
            assertEquals("Expected AssetFileDescriptor to be closed via use {}", 1, closeCount.get())
            assertEquals(
                contentUri,
                NotificationToneUriValidator.resolveSoundUri(
                    context = app,
                    toneUri = contentUri.toString(),
                    defaultUriProvider = { Settings.System.DEFAULT_NOTIFICATION_URI },
                ),
            )
            assertEquals(2, closeCount.get())
        } finally {
            val _ = file.delete()
        }
    }

    @Test
    fun missingAndroidResourceUriFallsBackToDefault() {
        val missingResUri = "android.resource://${app.packageName}/raw/nonexistent_tone_99999".toUri()
        assertFalse(NotificationToneUriValidator.isReadable(app, missingResUri))
        assertEquals(
            Settings.System.DEFAULT_NOTIFICATION_URI,
            NotificationToneUriValidator.resolveSoundUri(
                context = app,
                toneUri = missingResUri.toString(),
                defaultUriProvider = { Settings.System.DEFAULT_NOTIFICATION_URI },
            ),
        )
    }

    @Test
    fun exceptionsFromOpenAssetFileDescriptorFallBackToDefault() {
        val cases = listOf(
            "security" to SecurityException("permission revoked"),
            "notfound" to FileNotFoundException("deleted file"),
            "io" to IOException("storage unmounted"),
            "illegalarg" to IllegalArgumentException("malformed authority"),
        )
        for ((suffix, ex) in cases) {
            val authority = "app.linkpoint.test.tones.$suffix"
            val customUri = "content://$authority/failing".toUri()
            registerProvider(authority) { _, _ -> throw ex }
            assertFalse("Expected false for ${ex::class.simpleName}", NotificationToneUriValidator.isReadable(app, customUri))
            assertEquals(
                "Expected default fallback for ${ex::class.simpleName}",
                Settings.System.DEFAULT_RINGTONE_URI,
                NotificationToneUriValidator.resolveSoundUri(
                    context = app,
                    toneUri = customUri.toString(),
                    ringtoneType = RingtoneManager.TYPE_RINGTONE,
                    defaultUriProvider = { Settings.System.DEFAULT_RINGTONE_URI },
                ),
            )
        }
    }

    @Test
    fun malformedUnsupportedSilentAndDefaultUrisAreHandledCorrectly() {
        val checkerCalls = AtomicInteger(0)
        val countingChecker: (Context, Uri) -> Boolean = { context, uri ->
            val _ = checkerCalls.incrementAndGet()
            NotificationToneUriValidator.isReadable(context, uri)
        }

        assertNull(
            NotificationToneUriValidator.resolveSoundUri(
                context = app,
                toneUri = Prefs.NOTIFICATION_TONE_SILENT,
                defaultUriProvider = { Settings.System.DEFAULT_NOTIFICATION_URI },
                readabilityChecker = countingChecker,
            ),
        )
        assertEquals(
            Settings.System.DEFAULT_NOTIFICATION_URI,
            NotificationToneUriValidator.resolveSoundUri(
                context = app,
                toneUri = null,
                defaultUriProvider = { Settings.System.DEFAULT_NOTIFICATION_URI },
                readabilityChecker = countingChecker,
            ),
        )
        assertEquals(
            Settings.System.DEFAULT_NOTIFICATION_URI,
            NotificationToneUriValidator.resolveSoundUri(
                context = app,
                toneUri = "   ",
                defaultUriProvider = { Settings.System.DEFAULT_NOTIFICATION_URI },
                readabilityChecker = countingChecker,
            ),
        )
        assertEquals("Default and silent tones should not invoke readabilityChecker", 0, checkerCalls.get())

        assertFalse(NotificationToneUriValidator.isReadable(app, "not-a-valid-uri".toUri()))
        assertFalse(NotificationToneUriValidator.isReadable(app, "https://example.com/tone.ogg".toUri()))
        assertEquals(
            Settings.System.DEFAULT_NOTIFICATION_URI,
            NotificationToneUriValidator.resolveSoundUri(
                context = app,
                toneUri = "not-a-valid-uri",
                defaultUriProvider = { Settings.System.DEFAULT_NOTIFICATION_URI },
            ),
        )
        assertEquals(
            Settings.System.DEFAULT_NOTIFICATION_URI,
            NotificationToneUriValidator.resolveSoundUri(
                context = app,
                toneUri = "https://example.com/tone.ogg",
                defaultUriProvider = { Settings.System.DEFAULT_NOTIFICATION_URI },
            ),
        )
    }

    @Test
    fun takePersistableReadPermissionGrantsWhenSupportedAndIgnoresSecurityException() {
        val contentUri = "content://app.linkpoint.test.tones/persistable".toUri()
        var capturedFlags = 0
        val grantingResolver = object : ContentResolver(app) {
            override fun takePersistableUriPermission(uri: Uri, modeFlags: Int) {
                capturedFlags = modeFlags
            }
        }
        assertTrue(
            NotificationToneUriValidator.takePersistableReadPermission(
                context = contextWithResolver(grantingResolver),
                uri = contentUri,
            ),
        )
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, capturedFlags)

        val rejectingResolver = object : ContentResolver(app) {
            override fun takePersistableUriPermission(uri: Uri, modeFlags: Int): Unit = throw SecurityException("provider does not support persistable permissions")
        }
        assertFalse(
            NotificationToneUriValidator.takePersistableReadPermission(
                context = contextWithResolver(rejectingResolver),
                uri = contentUri,
            ),
        )

        assertFalse(
            NotificationToneUriValidator.takePersistableReadPermission(
                context = contextWithResolver(grantingResolver),
                uri = "file:///tmp/tone.ogg".toUri(),
            ),
        )
    }

    @Test
    fun mediaStoreAudioUrisSucceedViaSystemDelegatedValidationOnSecurityException() {
        val externalUri = "content://media/external/audio/media/42".toUri()
        val externalPrimaryUri = "content://media/external_primary/audio/media/99?title=Chime&canonical=1".toUri()
        val internalUri = "content://media/internal/audio/media/7".toUri()
        val validUris = setOf(externalUri, externalPrimaryUri, internalUri)

        registerProvider(
            authority = MediaStore.AUTHORITY,
            queryHandler = { uri -> if (uri in validUris) titleCursor("Custom Chime") else null },
            typeHandler = { uri -> if (uri in validUris) "audio/ogg" else null },
        ) { _, _ ->
            throw SecurityException("Scoped Storage denies direct open without READ_MEDIA_AUDIO")
        }

        for (uri in validUris) {
            assertTrue("Expected MediaStore audio URI to be accepted: $uri", NotificationToneUriValidator.isReadable(app, uri))
            assertEquals(
                uri,
                NotificationToneUriValidator.resolveSoundUri(
                    context = app,
                    toneUri = uri.toString(),
                    defaultUriProvider = { Settings.System.DEFAULT_NOTIFICATION_URI },
                ),
            )
        }
    }

    @Test
    fun audioMimeTypeAloneDoesNotValidateMissingMediaStoreItem() {
        val existing = "content://media/external/audio/media/42".toUri()
        val missing = "content://media/external/audio/media/404".toUri()
        registerProvider(
            authority = MediaStore.AUTHORITY,
            queryHandler = { uri -> if (uri == existing) titleCursor("Chime") else null },
            typeHandler = { MediaStore.Audio.Media.ENTRY_CONTENT_TYPE },
        ) { _, _ -> throw SecurityException("Direct open denied") }

        fun delegatedReadability(uri: Uri): Boolean = NotificationToneUriValidator.isReadable(app, uri) { context, deniedUri ->
            NotificationToneUriValidator.resolveSystemDelegatedTone(context, deniedUri) { _, _ -> null }
        }

        assertTrue(delegatedReadability(existing))
        assertFalse(delegatedReadability(missing))
    }

    @Test
    fun ringtoneManagerDefaultUriSucceedsViaSystemDelegatedValidationOnSecurityException() {
        val defaultNotificationUri = Settings.System.DEFAULT_NOTIFICATION_URI
        val defaultRingtoneUri = Settings.System.DEFAULT_RINGTONE_URI
        registerProvider(authority = Settings.AUTHORITY) { _, _ ->
            throw SecurityException("Settings provider denied direct stream open")
        }

        assertTrue(NotificationToneUriValidator.isReadable(app, defaultNotificationUri))
        assertTrue(NotificationToneUriValidator.isReadable(app, defaultRingtoneUri))
    }

    @Test
    fun missingDeletedNonAudioMediaStoreAndRevokedSafUrisFallBackToDefault() {
        val deletedMediaStoreUri = "content://media/external/audio/media/404".toUri()
        val missingMetadataMediaStoreUri = "content://media/external/audio/media/405".toUri()
        val nonAudioMediaStoreUri = "content://media/external/images/media/42".toUri()
        val collectionMediaStoreUri = "content://media/external/audio/media".toUri()

        registerProvider(
            authority = MediaStore.AUTHORITY,
            queryHandler = { null },
            typeHandler = { null },
        ) { uri, _ ->
            if (uri == deletedMediaStoreUri) {
                throw FileNotFoundException("deleted media store file")
            } else {
                throw SecurityException("Scoped Storage denies direct open")
            }
        }

        assertFalse(NotificationToneUriValidator.isReadable(app, deletedMediaStoreUri))
        assertEquals(
            Settings.System.DEFAULT_NOTIFICATION_URI,
            NotificationToneUriValidator.resolveSoundUri(
                context = app,
                toneUri = deletedMediaStoreUri.toString(),
                defaultUriProvider = { Settings.System.DEFAULT_NOTIFICATION_URI },
            ),
        )

        assertFalse(NotificationToneUriValidator.isReadable(app, missingMetadataMediaStoreUri))
        assertEquals(
            Settings.System.DEFAULT_NOTIFICATION_URI,
            NotificationToneUriValidator.resolveSoundUri(
                context = app,
                toneUri = missingMetadataMediaStoreUri.toString(),
                defaultUriProvider = { Settings.System.DEFAULT_NOTIFICATION_URI },
            ),
        )

        assertFalse(
            NotificationToneUriValidator.isReadable(
                context = app,
                uri = "content://media/external/audio/media/500".toUri(),
                systemRingtoneResolver = { _, _ -> false },
            ),
        )
        assertFalse(NotificationToneUriValidator.isReadable(app, nonAudioMediaStoreUri))
        assertFalse(NotificationToneUriValidator.isReadable(app, collectionMediaStoreUri))

        val safAuthority = "com.android.externalstorage.documents"
        val revokedSafUri = "content://$safAuthority/document/primary%3ARingtones%2Fchime.ogg".toUri()
        registerProvider(
            authority = safAuthority,
            queryHandler = { titleCursor("Revoked SAF Tone") },
            typeHandler = { "audio/ogg" },
        ) { _, _ ->
            throw SecurityException("SAF persistable read grant revoked")
        }

        assertFalse(NotificationToneUriValidator.isReadable(app, revokedSafUri))
        assertEquals(
            Settings.System.DEFAULT_NOTIFICATION_URI,
            NotificationToneUriValidator.resolveSoundUri(
                context = app,
                toneUri = revokedSafUri.toString(),
                defaultUriProvider = { Settings.System.DEFAULT_NOTIFICATION_URI },
            ),
        )
    }
}
