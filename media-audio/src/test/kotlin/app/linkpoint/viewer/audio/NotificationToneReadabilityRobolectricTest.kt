package app.linkpoint.viewer.audio

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.voice.VoiceCallNotifications
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.io.FileNotFoundException

@RunWith(RobolectricTestRunner::class)
class NotificationToneReadabilityRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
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
        openAssetHandler: (Uri) -> AssetFileDescriptor?,
    ) {
        val provider = FakeToneContentProvider(openAssetHandler, queryHandler, typeHandler)
        provider.attachInfo(app, ProviderInfo().apply { this.authority = authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
    }

    private fun titleCursor(title: String): Cursor = MatrixCursor(arrayOf(MediaStore.Audio.Media.TITLE)).apply {
        addRow(arrayOf(title))
    }

    private class FakeToneContentProvider(
        private val openAssetHandler: (Uri) -> AssetFileDescriptor?,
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
        override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? = openAssetHandler(uri)
    }

    @Test
    fun voiceCallSoundResolversFallBackOnDeletedPermissionDeniedAndMalformedUris() {
        val file = createTempToneFile("voice_readable_tone.ogg")
        try {
            val readableUri = Uri.fromFile(file)
            assertEquals(
                readableUri,
                VoiceCallNotifications.resolveIncomingRingtoneSoundUri(app, readableUri.toString()),
            )
            assertEquals(
                readableUri,
                VoiceCallNotifications.resolveMissedCallSoundUri(app, readableUri.toString()),
            )

            val _ = file.delete()
            val expectedIncomingDefault = runCatching {
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            }.getOrNull() ?: Settings.System.DEFAULT_RINGTONE_URI
            val expectedMissedDefault = runCatching {
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            }.getOrNull() ?: Settings.System.DEFAULT_NOTIFICATION_URI

            assertEquals(
                expectedIncomingDefault,
                VoiceCallNotifications.resolveIncomingRingtoneSoundUri(app, readableUri.toString()),
            )
            assertEquals(
                expectedMissedDefault,
                VoiceCallNotifications.resolveMissedCallSoundUri(app, readableUri.toString()),
            )

            val deniedAuthority = "app.linkpoint.test.voice.denied"
            registerProvider(deniedAuthority) { throw SecurityException("permission revoked") }
            val contentUri = "content://$deniedAuthority/revoked"
            assertEquals(
                expectedIncomingDefault,
                VoiceCallNotifications.resolveIncomingRingtoneSoundUri(app, contentUri),
            )
            assertEquals(
                expectedMissedDefault,
                VoiceCallNotifications.resolveMissedCallSoundUri(app, contentUri),
            )

            assertEquals(
                expectedIncomingDefault,
                VoiceCallNotifications.resolveIncomingRingtoneSoundUri(app, "malformed-uri"),
            )
            assertNull(VoiceCallNotifications.resolveIncomingRingtoneSoundUri(app, Prefs.NOTIFICATION_TONE_SILENT))
            assertNull(VoiceCallNotifications.resolveMissedCallSoundUri(app, Prefs.NOTIFICATION_TONE_SILENT))
        } finally {
            val _ = file.delete()
        }
    }

    @Test
    fun createAndroidRingtoneHandleFallsBackToDefaultWhenCustomUriIsUnreadable() {
        val missingAuthority = "app.linkpoint.test.preview.missing"
        val unreadableUri = "content://$missingAuthority/deleted".toUri()
        registerProvider(missingAuthority) { throw FileNotFoundException("gone") }
        val queriedUris = ArrayList<Uri>()
        val expectedDefault = runCatching {
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        }.getOrNull()

        val handle = ManagedAndroidRingtonePlayer.createAndroidRingtoneHandle(
            appContext = app,
            uriString = unreadableUri.toString(),
            ringtoneType = RingtoneManager.TYPE_NOTIFICATION,
            looping = false,
            ringtoneLookup = { _, uri ->
                val _ = queriedUris.add(uri)
                // Simulate Android returning a non-null Ringtone even for dead URIs.
                Shadow.newInstanceOf(Ringtone::class.java)
            },
        )

        assertNotNull("Expected fallback RingtoneHandle for default tone", handle)
        assertEquals(listOfNotNull(expectedDefault), queriedUris)
    }

    @Test
    fun createAndroidRingtoneHandleUsesCustomUriWhenReadableAndReturnsNullForSilent() {
        val file = createTempToneFile("preview_readable_tone.ogg")
        val readableAuthority = "app.linkpoint.test.preview.valid"
        val customUri = "content://$readableAuthority/valid".toUri()
        registerProvider(readableAuthority) { uri ->
            if (uri != customUri) return@registerProvider null
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            AssetFileDescriptor(pfd, 0L, AssetFileDescriptor.UNKNOWN_LENGTH)
        }
        val queriedUris = ArrayList<Uri>()
        try {
            val handle = ManagedAndroidRingtonePlayer.createAndroidRingtoneHandle(
                appContext = app,
                uriString = customUri.toString(),
                ringtoneType = RingtoneManager.TYPE_RINGTONE,
                looping = false,
                ringtoneLookup = { _, uri ->
                    val _ = queriedUris.add(uri)
                    Shadow.newInstanceOf(Ringtone::class.java)
                },
            )
            assertNotNull(handle)
            assertEquals(listOf(customUri), queriedUris)

            val silentHandle = ManagedAndroidRingtonePlayer.createAndroidRingtoneHandle(
                appContext = app,
                uriString = Prefs.NOTIFICATION_TONE_SILENT,
                ringtoneType = RingtoneManager.TYPE_NOTIFICATION,
                looping = false,
                ringtoneLookup = { _, _ -> error("Silent tone must not query RingtoneManager") },
            )
            assertNull(silentHandle)
        } finally {
            val _ = file.delete()
        }
    }

    @Test
    fun voiceCallResolversPreserveExternalMediaStoreUriOnSecurityExceptionAndRejectMissing() {
        val externalUri = "content://media/external/audio/media/42".toUri()
        val externalPrimaryUri = "content://media/external_primary/audio/media/77".toUri()
        val deletedMediaStoreUri = "content://media/external/audio/media/404".toUri()
        val missingMetadataUri = "content://media/external/audio/media/405".toUri()
        val validUris = setOf(externalUri, externalPrimaryUri)

        registerProvider(
            authority = MediaStore.AUTHORITY,
            queryHandler = { uri -> if (uri in validUris) titleCursor("Voice Ringtone") else null },
            typeHandler = { uri -> if (uri in validUris) "audio/ogg" else null },
        ) { uri ->
            if (uri == deletedMediaStoreUri) {
                throw FileNotFoundException("deleted ringtone")
            } else {
                throw SecurityException("Scoped Storage denies direct open")
            }
        }

        val expectedIncomingDefault = runCatching {
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        }.getOrNull() ?: Settings.System.DEFAULT_RINGTONE_URI
        val expectedMissedDefault = runCatching {
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        }.getOrNull() ?: Settings.System.DEFAULT_NOTIFICATION_URI

        assertEquals(
            externalUri,
            VoiceCallNotifications.resolveIncomingRingtoneSoundUri(app, externalUri.toString()),
        )
        assertEquals(
            externalPrimaryUri,
            VoiceCallNotifications.resolveMissedCallSoundUri(app, externalPrimaryUri.toString()),
        )
        assertEquals(
            expectedIncomingDefault,
            VoiceCallNotifications.resolveIncomingRingtoneSoundUri(app, deletedMediaStoreUri.toString()),
        )
        assertEquals(
            expectedMissedDefault,
            VoiceCallNotifications.resolveMissedCallSoundUri(app, missingMetadataUri.toString()),
        )
    }

    @Test
    fun createAndroidRingtoneHandlePassesValidatedExternalMediaStoreUriToRingtoneLookup() {
        val externalUri = "content://media/external/audio/media/88".toUri()
        registerProvider(
            authority = MediaStore.AUTHORITY,
            queryHandler = { uri -> if (uri == externalUri) titleCursor("External Preview Tone") else null },
            typeHandler = { uri -> if (uri == externalUri) "audio/mpeg" else null },
        ) {
            throw SecurityException("Scoped Storage denies direct open without READ_MEDIA_AUDIO")
        }

        val queriedUris = ArrayList<Uri>()
        val handle = ManagedAndroidRingtonePlayer.createAndroidRingtoneHandle(
            appContext = app,
            uriString = externalUri.toString(),
            ringtoneType = RingtoneManager.TYPE_RINGTONE,
            looping = false,
            ringtoneLookup = { _, uri ->
                val _ = queriedUris.add(uri)
                Shadow.newInstanceOf(Ringtone::class.java)
            },
        )

        assertNotNull("Expected RingtoneHandle for validated external MediaStore URI", handle)
        assertEquals(listOf(externalUri), queriedUris)
    }
}
