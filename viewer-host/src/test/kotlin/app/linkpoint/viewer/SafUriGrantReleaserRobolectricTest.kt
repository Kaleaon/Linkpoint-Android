package app.linkpoint.viewer

import android.app.Application
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.UriPermission
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.scene.LocalMeshBudgetExceededException
import app.linkpoint.core.scene.LocalMeshRegistry
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.putObjectLocal
import app.linkpoint.viewer.data.DebugSettingResetResult
import app.linkpoint.viewer.data.DebugSettingWriteResult
import app.linkpoint.viewer.data.NotificationToneUriValidator
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupDocument
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.TypedPrefValue
import app.linkpoint.viewer.data.saveLslPreprocessorConfig
import app.linkpoint.viewer.data.setNotificationToneUri
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import app.linkpoint.viewer.world.WorldRenderEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.lang.reflect.Proxy
import java.util.UUID
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SafUriGrantReleaserRobolectricTest {
    // Keep persistence synchronous while allowing the store to limit parallelism.
    private val immediateIo = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) = block.run()
    }

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { 0 },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.ic_dialog_info },
        )
        MediaAudioHostBridge.install(
            resourceProvider = object : MediaAudioResourceProvider {
                override fun stringResId(key: MediaAudioStringKey): Int = android.R.string.ok
                override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
            },
        )
        clearAllPersistedUriPermissions()
    }

    @After
    fun tearDown() {
        clearAllPersistedUriPermissions()
    }

    private fun clearAllPersistedUriPermissions() {
        val cr = app.contentResolver
        for (perm in cr.persistedUriPermissions.toList()) {
            val flags = (if (perm.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                (if (perm.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
            if (flags != 0) {
                val _ = runCatching {
                    cr.releasePersistableUriPermission(perm.uri, flags)
                }
            }
        }
    }

    private fun createHost(
        prefsName: String,
        persistenceIoDispatcher: CoroutineDispatcher = immediateIo,
    ): ViewerHost {
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(
            app = app,
            prefs = Prefs(sp),
            persistenceIoDispatcher = persistenceIoDispatcher,
        ).apply {
            toneRotationDispatcher = Dispatchers.Unconfined
        }
    }

    private fun persistReadGrant(uri: Uri) {
        app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    private fun persistWriteGrant(uri: Uri, includeRead: Boolean = false) {
        val flags = if (includeRead) {
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        } else {
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        }
        app.contentResolver.takePersistableUriPermission(uri, flags)
    }

    private fun hasPersistedReadGrant(uri: Uri): Boolean = app.contentResolver.persistedUriPermissions.any { perm ->
        perm.uri == uri && perm.isReadPermission
    }

    private fun hasPersistedWriteGrant(uri: Uri): Boolean = app.contentResolver.persistedUriPermissions.any { perm ->
        perm.uri == uri && perm.isWritePermission
    }

    private fun registerPersistedGrantToneProvider(authority: String = "app.linkpoint.test.saf"): File {
        val toneFile = File.createTempFile("saf_tone_test_", ".ogg", app.cacheDir).apply {
            writeBytes(byteArrayOf(0x4F, 0x67, 0x67, 0x53))
        }
        val provider = object : ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?,
            ): Cursor? = null

            override fun getType(uri: Uri): String = "audio/ogg"
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

            override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
                if (!hasPersistedReadGrant(uri)) {
                    throw SecurityException("Missing persisted read grant for $uri")
                }
                val pfd = ParcelFileDescriptor.open(toneFile, ParcelFileDescriptor.MODE_READ_ONLY)
                return AssetFileDescriptor(pfd, 0L, AssetFileDescriptor.UNKNOWN_LENGTH)
            }
        }
        provider.attachInfo(app, ProviderInfo().apply { this.authority = authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
        return toneFile
    }

    private fun minimalColladaBytes(): ByteArray = """
        <?xml version="1.0" encoding="utf-8"?>
        <COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
          <asset><up_axis>Z_UP</up_axis></asset>
          <library_geometries>
            <geometry id="tri-mesh" name="Tri">
              <mesh>
                <source id="tri-pos">
                  <float_array id="tri-pos-arr" count="12">
                    0 0 0  1 0 0  0 1 0  0 0 1
                  </float_array>
                  <technique_common>
                    <accessor source="#tri-pos-arr" count="4" stride="3">
                      <param name="X" type="float"/><param name="Y" type="float"/><param name="Z" type="float"/>
                    </accessor>
                  </technique_common>
                </source>
                <vertices id="tri-verts">
                  <input semantic="POSITION" source="#tri-pos"/>
                </vertices>
                <triangles count="2">
                  <input semantic="VERTEX" source="#tri-verts" offset="0"/>
                  <p>0 1 2  0 2 3</p>
                </triangles>
              </mesh>
            </geometry>
          </library_geometries>
        </COLLADA>
    """.trimIndent().toByteArray(Charsets.UTF_8)

    @Test
    fun reloadLocalMeshPersistsNewUriAndReleasesReplacedUriWhenUnreferenced() {
        val host = createHost("saf_mesh_reload_test")
        val oldUri = "content://app.linkpoint.test.saf/document/mesh_v1.dae".toUri()
        val newUri = "content://app.linkpoint.test.saf/document/mesh_v2.dae".toUri()
        persistReadGrant(oldUri)
        persistReadGrant(newUri)

        val entry = host.localMeshController.registerLocalMesh(
            displayName = "Cube",
            sourceBytes = minimalColladaBytes(),
            sourceFileName = "mesh_v1.dae",
            sourceUriString = oldUri.toString(),
        )
        assertEquals(oldUri.toString(), entry.sourceUri)
        assertTrue(hasPersistedReadGrant(oldUri))

        val reloaded = host.localMeshController.reloadLocalMesh(
            localMeshId = entry.id,
            sourceBytes = minimalColladaBytes(),
            sourceUri = newUri.toString(),
        )
        assertNotNull(reloaded)
        assertEquals(newUri.toString(), reloaded?.sourceUri)
        assertFalse("Replaced unreferenced mesh URI should be released", hasPersistedReadGrant(oldUri))
        assertTrue("New mesh URI should remain persisted", hasPersistedReadGrant(newUri))
    }

    @Test
    fun removeRetainsGrantDuringUndoAndFinalizeReleasesWhenUnreferenced() {
        val host = createHost("saf_mesh_undo_test")
        val meshUri = "content://app.linkpoint.test.saf/document/undo_mesh.dae".toUri()
        persistReadGrant(meshUri)

        val entry = host.localMeshController.registerLocalMesh(
            displayName = "UndoMesh",
            sourceBytes = minimalColladaBytes(),
            sourceFileName = "undo_mesh.dae",
            sourceUriString = meshUri.toString(),
        )
        val restores = host.localMeshController.removeLocalMesh(entry.id)
        assertTrue("Grant must be retained during undo window", hasPersistedReadGrant(meshUri))

        val restored = host.localMeshController.undoRemoveLocalMesh(entry, restores)
        assertEquals(meshUri.toString(), restored.sourceUri)
        assertTrue("Grant must remain active after undo", hasPersistedReadGrant(meshUri))

        val _ = host.localMeshController.removeLocalMesh(restored.id)
        assertTrue("Grant must still be retained before finalize", hasPersistedReadGrant(meshUri))

        host.localMeshController.finalizeLocalMeshRemoval(restored.sourceUri)
        assertFalse("Grant must be released once removal is finalized", hasPersistedReadGrant(meshUri))
    }

    @Test
    fun lruEvictionReleasesEvictedGrantsAcrossRegisterReloadAndUndo() {
        val host = createHost("saf_mesh_eviction_test")
        val _ = host.session.localMeshes.updateBudget(maxEntries = 2, maxTotalBytes = 64L * 1024L * 1024L)
        val uri1 = "content://app.linkpoint.test.saf/document/evict_1.dae".toUri()
        val uri2 = "content://app.linkpoint.test.saf/document/evict_2.dae".toUri()
        val uri3 = "content://app.linkpoint.test.saf/document/evict_3.dae".toUri()
        persistReadGrant(uri1)
        persistReadGrant(uri2)
        persistReadGrant(uri3)

        val e1 = host.localMeshController.registerLocalMesh("M1", minimalColladaBytes(), "m1.dae", uri1.toString())
        val e2 = host.localMeshController.registerLocalMesh("M2", minimalColladaBytes(), "m2.dae", uri2.toString())
        assertTrue(hasPersistedReadGrant(uri1))
        assertTrue(hasPersistedReadGrant(uri2))

        // Registering a 3rd entry evicts e1 (LRU) and releases uri1.
        val e3 = host.localMeshController.registerLocalMesh("M3", minimalColladaBytes(), "m3.dae", uri3.toString())
        assertFalse("Evicted entry URI must be released on register", hasPersistedReadGrant(uri1))
        assertTrue(hasPersistedReadGrant(uri2))
        assertTrue(hasPersistedReadGrant(uri3))

        // Undo re-registering e1 when budget is full evicts e2 and releases uri2.
        persistReadGrant(uri1)
        val _ = host.localMeshController.undoRemoveLocalMesh(e1, emptyList())
        assertFalse("Evicted entry URI must be released on undoRemoveLocalMesh", hasPersistedReadGrant(uri2))
        assertTrue(hasPersistedReadGrant(uri3))
        assertTrue(hasPersistedReadGrant(uri1))

        // Tightening byte budget during reloadLocalMesh evicts oldest unprotected entry (e3) and releases uri3.
        val singleEntryBytes = e1.residentBytes + 1024L
        val _ = host.session.localMeshes.updateBudget(maxEntries = 2, maxTotalBytes = singleEntryBytes * 3L)
        val reloadedId = host.session.localMeshes.activeEntries.value.last().id
        val _ = host.session.localMeshes.updateBudget(maxEntries = 2, maxTotalBytes = e3.residentBytes + e1.residentBytes)
        val extraBytes = (e3.residentBytes / 2L).coerceIn(64L, 512L).toInt()
        val largerDae = (String(minimalColladaBytes(), Charsets.UTF_8) + "\n<!-- " + "x".repeat(extraBytes) + " -->").toByteArray(Charsets.UTF_8)
        val _ = host.localMeshController.reloadLocalMesh(reloadedId, sourceBytes = largerDae)
        assertFalse("Evicted entry URI must be released on reloadLocalMesh", hasPersistedReadGrant(uri3))
        assertTrue(hasPersistedReadGrant(uri1))
        assertNotNull(e2)
    }

    @Test
    fun clearAllLocalMeshesReleasesUnreferencedGrantsAndRetainsShared() {
        val host = createHost("saf_mesh_clear_all_test")
        val unsharedUri = "content://app.linkpoint.test.saf/document/clear_1.dae".toUri()
        val sharedWithToneUri = "content://app.linkpoint.test.saf/document/clear_shared.dae".toUri()
        persistReadGrant(unsharedUri)
        persistReadGrant(sharedWithToneUri)

        val _ = host.localMeshController.registerLocalMesh("U1", minimalColladaBytes(), "u1.dae", unsharedUri.toString())
        val _ = host.localMeshController.registerLocalMesh("S1", minimalColladaBytes(), "s1.dae", sharedWithToneUri.toString())
        runBlocking {
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, sharedWithToneUri.toString())
            host.awaitPendingToneRotations()
        }

        host.localMeshController.clearAllLocalMeshes()
        assertFalse("Unshared mesh URI must be released on clearAllLocalMeshes", hasPersistedReadGrant(unsharedUri))
        assertTrue("Mesh URI still referenced by a tone slot must be retained", hasPersistedReadGrant(sharedWithToneUri))
    }

    @Test
    fun allFourToneSettersReleasePriorGrantsOnReplaceResetAndSilent() = runBlocking {
        val host = createHost("saf_all_four_tones_test")
        val notifUri1 = "content://app.linkpoint.test.saf/tones/notif_1.ogg".toUri()
        val notifUri2 = "content://app.linkpoint.test.saf/tones/notif_2.ogg".toUri()
        val incomingUri = "content://app.linkpoint.test.saf/tones/incoming.ogg".toUri()
        val missedUri = "content://app.linkpoint.test.saf/tones/missed.ogg".toUri()
        val updatesUri = "content://app.linkpoint.test.saf/tones/updates.ogg".toUri()
        listOf(notifUri1, notifUri2, incomingUri, missedUri, updatesUri).forEach(::persistReadGrant)

        // 1. setNotificationTone: replace then reset to default
        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, notifUri1.toString())
        host.awaitPendingToneRotations()
        assertTrue(hasPersistedReadGrant(notifUri1))

        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, notifUri2.toString())
        host.awaitPendingToneRotations()
        assertFalse("Replaced notification tone URI must be released", hasPersistedReadGrant(notifUri1))
        assertTrue(hasPersistedReadGrant(notifUri2))

        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, null)
        host.awaitPendingToneRotations()
        assertFalse("Reset-to-default notification tone URI must be released", hasPersistedReadGrant(notifUri2))

        // 2. setIncomingVoiceCallRingtone: set then switch to silent
        host.setIncomingVoiceCallRingtone(incomingUri.toString())
        host.awaitPendingToneRotations()
        assertTrue(hasPersistedReadGrant(incomingUri))

        host.setIncomingVoiceCallRingtone(Prefs.NOTIFICATION_TONE_SILENT)
        host.awaitPendingToneRotations()
        assertFalse("Superseded incoming call ringtone URI must be released", hasPersistedReadGrant(incomingUri))

        // 3. setMissedVoiceCallTone: set then reset to default
        host.setMissedVoiceCallTone(missedUri.toString())
        host.awaitPendingToneRotations()
        assertTrue(hasPersistedReadGrant(missedUri))

        host.setMissedVoiceCallTone(null)
        host.awaitPendingToneRotations()
        assertFalse("Superseded missed call tone URI must be released", hasPersistedReadGrant(missedUri))

        // 4. setAppUpdatesTone: set then switch to silent
        host.setAppUpdatesTone(updatesUri.toString())
        host.awaitPendingToneRotations()
        assertTrue(hasPersistedReadGrant(updatesUri))

        host.setAppUpdatesTone(Prefs.NOTIFICATION_TONE_SILENT)
        host.awaitPendingToneRotations()
        assertFalse("Superseded app updates tone URI must be released", hasPersistedReadGrant(updatesUri))
    }

    @Test
    fun sharedUriRetentionAcrossMeshesTonesAndLslIncludeFolder() = runBlocking {
        val host = createHost("saf_shared_retention_test")
        val sharedMeshUri = "content://app.linkpoint.test.saf/shared/mesh.dae".toUri()
        val sharedToneUri = "content://app.linkpoint.test.saf/shared/tone.ogg".toUri()
        val lslTreeUri = "content://app.linkpoint.test.saf/tree/lsl_includes".toUri()
        persistReadGrant(sharedMeshUri)
        persistReadGrant(sharedToneUri)
        persistReadGrant(lslTreeUri)

        // Two local mesh entries sharing the same URI
        val m1 = host.localMeshController.registerLocalMesh("M1", minimalColladaBytes(), "m1.dae", sharedMeshUri.toString())
        val m2 = host.localMeshController.registerLocalMesh("M2", minimalColladaBytes(), "m2.dae", sharedMeshUri.toString())
        val _ = host.localMeshController.removeLocalMesh(m1.id)
        host.localMeshController.finalizeLocalMeshRemoval(m1.sourceUri)
        assertTrue("Shared mesh URI must stay persisted while second mesh uses it", hasPersistedReadGrant(sharedMeshUri))

        val _ = host.localMeshController.removeLocalMesh(m2.id)
        host.localMeshController.finalizeLocalMeshRemoval(m2.sourceUri)
        assertFalse("Shared mesh URI must be released once last mesh releases it", hasPersistedReadGrant(sharedMeshUri))

        // Two tone slots sharing the same URI
        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, sharedToneUri.toString())
        host.setMissedVoiceCallTone(sharedToneUri.toString())
        host.awaitPendingToneRotations()

        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, null)
        host.awaitPendingToneRotations()
        assertTrue("Shared tone URI must stay persisted while missed call tone uses it", hasPersistedReadGrant(sharedToneUri))

        host.setMissedVoiceCallTone(null)
        host.awaitPendingToneRotations()
        assertFalse("Shared tone URI must be released once last tone slot clears it", hasPersistedReadGrant(sharedToneUri))

        // LSL include folder reference protects grant from release
        host.updateLslPreprocessorConfig {
            LslPreprocessorConfig(enabled = true, localIncludeFolderUri = lslTreeUri.toString())
        }
        assertFalse(host.releaseUnreferencedSafReadGrant(lslTreeUri.toString()))
        assertTrue("LSL include folder URI must stay persisted while configured", hasPersistedReadGrant(lslTreeUri))
    }

    @Test
    fun missingGrantNonContentSilentAndExceptionsAreHandledSafely() {
        val host = createHost("saf_safety_test")
        val unpersistedContentUri = "content://app.linkpoint.test.saf/never_persisted"
        assertFalse(host.releaseUnreferencedSafReadGrant(null))
        assertFalse(host.releaseUnreferencedSafReadGrant(""))
        assertFalse(host.releaseUnreferencedSafReadGrant("   "))
        assertFalse(host.releaseUnreferencedSafReadGrant(Prefs.NOTIFICATION_TONE_SILENT))
        assertFalse(host.releaseUnreferencedSafReadGrant("file:///sdcard/local_mesh.dae"))
        assertFalse(host.releaseUnreferencedSafReadGrant("android.resource://app.linkpoint.viewer/raw/beep"))
        assertFalse(host.releaseUnreferencedSafReadGrant(unpersistedContentUri))

        // Verify SecurityException and IllegalArgumentException from ContentResolver are swallowed safely
        val throwingUri = "content://app.linkpoint.test.saf/throws".toUri()
        val throwingApp = object : Application() {
            init {
                attachBaseContext(app)
            }

            private val fakeResolver = object : ContentResolver(app) {
                override fun getPersistedUriPermissions(): List<UriPermission> = app.contentResolver.persistedUriPermissions

                override fun releasePersistableUriPermission(uri: Uri, modeFlags: Int): Unit = throw SecurityException("already revoked")
            }

            override fun getContentResolver(): ContentResolver = fakeResolver
            override fun getApplicationContext(): Context = app
        }
        persistReadGrant(throwingUri)
        val throwingHost = ViewerHost(throwingApp, host.prefs)
        assertFalse(throwingHost.releaseUnreferencedSafReadGrant(throwingUri.toString()))
    }

    @Test
    fun settingsBackupImportRetainsGrantsUntilUndoOrFinalizeAcrossAllFourBranches() = runBlocking {
        val host = createHost("saf_backup_import_tones_test")
        val toneFile = registerPersistedGrantToneProvider()
        try {
            val oldImUri = "content://app.linkpoint.test.saf/backup/old_im.ogg".toUri()
            val newImUri = "content://app.linkpoint.test.saf/backup/new_im.ogg".toUri()
            val oldIncomingUri = "content://app.linkpoint.test.saf/backup/old_incoming.ogg".toUri()
            val newIncomingUri = "content://app.linkpoint.test.saf/backup/new_incoming.ogg".toUri()
            val oldMissedUri = "content://app.linkpoint.test.saf/backup/old_missed.ogg".toUri()
            val newMissedUri = "content://app.linkpoint.test.saf/backup/new_missed.ogg".toUri()
            val oldUpdatesUri = "content://app.linkpoint.test.saf/backup/old_updates.ogg".toUri()
            val newUpdatesUri = "content://app.linkpoint.test.saf/backup/new_updates.ogg".toUri()
            listOf(
                oldImUri,
                newImUri,
                oldIncomingUri,
                newIncomingUri,
                oldMissedUri,
                newMissedUri,
                oldUpdatesUri,
                newUpdatesUri,
            ).forEach(::persistReadGrant)

            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, oldImUri.toString())
            host.setIncomingVoiceCallRingtone(oldIncomingUri.toString())
            host.setMissedVoiceCallTone(oldMissedUri.toString())
            host.setAppUpdatesTone(oldUpdatesUri.toString())
            host.awaitPendingToneRotations()

            val document = SettingsBackupDocument(
                schemaVersion = SettingsBackupCodec.CURRENT_SCHEMA_VERSION,
                exportedAtUtc = "2026-12-26T00:00:00Z",
                appVersion = "1.0.0-test",
                categories = mapOf(
                    SettingsCategory.SOCIAL_AO to mapOf(
                        "notify_tone_${BackgroundNotificationChannel.PRIVATE_IM.channelId}" to
                            TypedPrefValue.StringVal(newImUri.toString()),
                        "notify_tone_${Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID}" to
                            TypedPrefValue.StringVal(newIncomingUri.toString()),
                        "notify_tone_${Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID}" to
                            TypedPrefValue.StringVal(newMissedUri.toString()),
                        "notify_tone_${Prefs.APP_UPDATES_TONE_CHANNEL_ID}" to
                            TypedPrefValue.StringVal(newUpdatesUri.toString()),
                    ),
                ),
            )
            val importResult = host.importSettingsBackup(document, setOf(SettingsCategory.SOCIAL_AO))
            host.awaitPendingToneRotations()

            // During the open Undo window, all four replaced grants must stay persisted.
            assertTrue("Replaced IM tone grant must be retained during Undo window", hasPersistedReadGrant(oldImUri))
            assertTrue("Replaced incoming call tone grant must be retained during Undo window", hasPersistedReadGrant(oldIncomingUri))
            assertTrue("Replaced missed call tone grant must be retained during Undo window", hasPersistedReadGrant(oldMissedUri))
            assertTrue("Replaced app updates tone grant must be retained during Undo window", hasPersistedReadGrant(oldUpdatesUri))
            assertTrue("Imported IM tone grant must remain persisted", hasPersistedReadGrant(newImUri))
            assertTrue("Imported incoming call tone grant must remain persisted", hasPersistedReadGrant(newIncomingUri))
            assertTrue("Imported missed call tone grant must remain persisted", hasPersistedReadGrant(newMissedUri))
            assertTrue("Imported app updates tone grant must remain persisted", hasPersistedReadGrant(newUpdatesUri))

            // Undo restores all four original tones with readable persisted grants and releases imported grants.
            host.restoreSettingsRollback(importResult.rollbackSnapshot)
            host.awaitPendingToneRotations()

            for (restoredUri in listOf(oldImUri, oldIncomingUri, oldMissedUri, oldUpdatesUri)) {
                assertTrue("Restored grant must remain persisted for $restoredUri", hasPersistedReadGrant(restoredUri))
                assertTrue("Restored tone URI must remain readable for $restoredUri", NotificationToneUriValidator.isReadable(app, restoredUri))
            }
            assertFalse("Imported IM tone grant must be released on rollback", hasPersistedReadGrant(newImUri))
            assertFalse("Imported incoming call tone grant must be released on rollback", hasPersistedReadGrant(newIncomingUri))
            assertFalse("Imported missed call tone grant must be released on rollback", hasPersistedReadGrant(newMissedUri))
            assertFalse("Imported app updates tone grant must be released on rollback", hasPersistedReadGrant(newUpdatesUri))

            // Re-import and finalize once Undo closes -> replaced grants must be released.
            listOf(newImUri, newIncomingUri, newMissedUri, newUpdatesUri).forEach(::persistReadGrant)
            val secondImport = host.importSettingsBackup(document, setOf(SettingsCategory.SOCIAL_AO))
            host.awaitPendingToneRotations()
            host.finalizeSettingsRollback(secondImport.rollbackSnapshot)

            assertFalse("Replaced IM tone grant must be released after finalize", hasPersistedReadGrant(oldImUri))
            assertFalse("Replaced incoming call tone grant must be released after finalize", hasPersistedReadGrant(oldIncomingUri))
            assertFalse("Replaced missed call tone grant must be released after finalize", hasPersistedReadGrant(oldMissedUri))
            assertFalse("Replaced app updates tone grant must be released after finalize", hasPersistedReadGrant(oldUpdatesUri))
            assertTrue("Imported IM tone grant must remain persisted after finalize", hasPersistedReadGrant(newImUri))
            assertTrue("Imported incoming call tone grant must remain persisted after finalize", hasPersistedReadGrant(newIncomingUri))
            assertTrue("Imported missed call tone grant must remain persisted after finalize", hasPersistedReadGrant(newMissedUri))
            assertTrue("Imported app updates tone grant must remain persisted after finalize", hasPersistedReadGrant(newUpdatesUri))
        } finally {
            val _ = toneFile.delete()
        }
    }

    @Test
    fun resetSettingsCategoriesAndRollbackRetainRestoredGrantsAndReleaseOnFinalize() = runBlocking {
        val host = createHost("saf_reset_rollback_tones_test")
        val toneFile = registerPersistedGrantToneProvider()
        try {
            val initialImUri = "content://app.linkpoint.test.saf/reset/im_initial.ogg".toUri()
            val initialIncomingUri = "content://app.linkpoint.test.saf/reset/incoming_initial.ogg".toUri()
            val initialMissedUri = "content://app.linkpoint.test.saf/reset/missed_initial.ogg".toUri()
            val initialUpdatesUri = "content://app.linkpoint.test.saf/reset/updates_initial.ogg".toUri()
            val afterResetImUri = "content://app.linkpoint.test.saf/reset/im_after_reset.ogg".toUri()
            val afterResetUpdatesUri = "content://app.linkpoint.test.saf/reset/updates_after_reset.ogg".toUri()
            listOf(
                initialImUri,
                initialIncomingUri,
                initialMissedUri,
                initialUpdatesUri,
                afterResetImUri,
                afterResetUpdatesUri,
            ).forEach(::persistReadGrant)

            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, initialImUri.toString())
            host.setIncomingVoiceCallRingtone(initialIncomingUri.toString())
            host.setMissedVoiceCallTone(initialMissedUri.toString())
            host.setAppUpdatesTone(initialUpdatesUri.toString())
            host.awaitPendingToneRotations()

            val rollback = host.resetSettingsCategories(setOf(SettingsCategory.SOCIAL_AO))
            host.awaitPendingToneRotations()

            assertTrue("IM tone grant must be retained during category reset Undo window", hasPersistedReadGrant(initialImUri))
            assertTrue("Incoming call tone grant must be retained during category reset Undo window", hasPersistedReadGrant(initialIncomingUri))
            assertTrue("Missed call tone grant must be retained during category reset Undo window", hasPersistedReadGrant(initialMissedUri))
            assertTrue("App updates tone grant must be retained during category reset Undo window", hasPersistedReadGrant(initialUpdatesUri))

            // Set new custom tones, then restore the rollback snapshot; restored grants stay readable and post-reset grants release.
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, afterResetImUri.toString())
            host.setAppUpdatesTone(afterResetUpdatesUri.toString())
            host.awaitPendingToneRotations()
            assertTrue(hasPersistedReadGrant(afterResetImUri))
            assertTrue(hasPersistedReadGrant(afterResetUpdatesUri))

            host.restoreSettingsRollback(rollback)
            host.awaitPendingToneRotations()

            for (restoredUri in listOf(initialImUri, initialIncomingUri, initialMissedUri, initialUpdatesUri)) {
                assertTrue("Restored grant must remain persisted for $restoredUri", hasPersistedReadGrant(restoredUri))
                assertTrue("Restored tone URI must remain readable for $restoredUri", NotificationToneUriValidator.isReadable(app, restoredUri))
            }
            assertFalse("Post-reset IM tone grant must be released on rollback", hasPersistedReadGrant(afterResetImUri))
            assertFalse("Post-reset app updates tone grant must be released on rollback", hasPersistedReadGrant(afterResetUpdatesUri))

            // Reset again and finalize once Undo expires -> all four grants must be released.
            val secondRollback = host.resetSettingsCategories(setOf(SettingsCategory.SOCIAL_AO))
            host.awaitPendingToneRotations()
            host.finalizeSettingsRollback(secondRollback)

            assertFalse("IM tone grant must be released on finalize", hasPersistedReadGrant(initialImUri))
            assertFalse("Incoming call tone grant must be released on finalize", hasPersistedReadGrant(initialIncomingUri))
            assertFalse("Missed call tone grant must be released on finalize", hasPersistedReadGrant(initialMissedUri))
            assertFalse("App updates tone grant must be released on finalize", hasPersistedReadGrant(initialUpdatesUri))
        } finally {
            val _ = toneFile.delete()
        }
    }

    @Test
    fun debugSettingWriteResetAndRollbackRetainRestoredGrantsAndReleaseOnFinalize() = runBlocking {
        val host = createHost("saf_debug_setting_tones_test")
        val toneFile = registerPersistedGrantToneProvider()
        try {
            val uri1 = "content://app.linkpoint.test.saf/debug/tone_1.ogg".toUri()
            val uri2 = "content://app.linkpoint.test.saf/debug/tone_2.ogg".toUri()
            val missedUri = "content://app.linkpoint.test.saf/debug/missed.ogg".toUri()
            listOf(uri1, uri2, missedUri).forEach(::persistReadGrant)

            val imKey = "notify_tone_${BackgroundNotificationChannel.PRIVATE_IM.channelId}"
            val missedKey = "notify_tone_${Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID}"

            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, uri1.toString())
            host.setMissedVoiceCallTone(missedUri.toString())
            host.awaitPendingToneRotations()
            assertTrue(hasPersistedReadGrant(uri1))
            assertTrue(hasPersistedReadGrant(missedUri))

            val writeResult = host.writeDebugSetting(imKey, TypedPrefValue.StringVal(uri2.toString()))
            assertTrue(writeResult is DebugSettingWriteResult.Success)
            host.awaitPendingToneRotations()
            assertTrue("Replaced IM tone grant must be retained during debug edit Undo window", hasPersistedReadGrant(uri1))
            assertTrue("Newly written IM tone grant must remain persisted", hasPersistedReadGrant(uri2))

            val rollback = (writeResult as DebugSettingWriteResult.Success).rollback
            assertTrue(host.restoreDebugSettingRollback(rollback))
            host.awaitPendingToneRotations()
            assertTrue("Restored IM tone grant must remain persisted after debug rollback", hasPersistedReadGrant(uri1))
            assertTrue("Restored IM tone URI must remain readable after debug rollback", NotificationToneUriValidator.isReadable(app, uri1))
            assertFalse("Written IM tone grant must be released on restoreDebugSettingRollback", hasPersistedReadGrant(uri2))

            val resetResult = host.resetDebugSetting(missedKey)
            assertTrue(resetResult is DebugSettingResetResult.Success)
            host.awaitPendingToneRotations()
            assertTrue("Missed call tone grant must be retained during debug reset Undo window", hasPersistedReadGrant(missedUri))

            val resetRollback = (resetResult as DebugSettingResetResult.Success).rollback
            host.finalizeDebugSettingRollback(resetRollback)
            assertFalse("Missed call tone grant must be released once debug reset Undo finalizes", hasPersistedReadGrant(missedUri))
        } finally {
            val _ = toneFile.delete()
        }
    }

    @Test
    fun prefsSyncRetainsSharedToneGrantsAcrossToneSlotsAndLocalMeshes() = runBlocking {
        val host = createHost("saf_prefs_sync_shared_retention_test")
        val sharedSlotsUri = "content://app.linkpoint.test.saf/shared_sync/slots.ogg".toUri()
        val sharedMeshUri = "content://app.linkpoint.test.saf/shared_sync/mesh_and_tone.ogg".toUri()
        val replacementUri = "content://app.linkpoint.test.saf/shared_sync/replacement.ogg".toUri()
        listOf(sharedSlotsUri, sharedMeshUri, replacementUri).forEach(::persistReadGrant)

        // Share sharedSlotsUri between PRIVATE_IM and missed call tone; share sharedMeshUri between app updates and a Local Mesh.
        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, sharedSlotsUri.toString())
        host.setMissedVoiceCallTone(sharedSlotsUri.toString())
        host.setAppUpdatesTone(sharedMeshUri.toString())
        host.awaitPendingToneRotations()
        val meshEntry = host.localMeshController.registerLocalMesh(
            displayName = "SharedMesh",
            sourceBytes = minimalColladaBytes(),
            sourceFileName = "shared.dae",
            sourceUriString = sharedMeshUri.toString(),
        )

        // Replace PRIVATE_IM via debug setting write; missed call still references sharedSlotsUri even after finalize.
        val imKey = "notify_tone_${BackgroundNotificationChannel.PRIVATE_IM.channelId}"
        val writeResult = host.writeDebugSetting(imKey, TypedPrefValue.StringVal(replacementUri.toString()))
        assertTrue(writeResult is DebugSettingWriteResult.Success)
        host.awaitPendingToneRotations()
        host.finalizeDebugSettingRollback((writeResult as DebugSettingWriteResult.Success).rollback)
        assertTrue("Shared tone URI must stay persisted while another tone slot references it", hasPersistedReadGrant(sharedSlotsUri))

        // Reset SOCIAL_AO category and finalize: clears missed call (releasing sharedSlotsUri) and clears app updates (retaining sharedMeshUri due to Local Mesh).
        val resetRollback = host.resetSettingsCategories(setOf(SettingsCategory.SOCIAL_AO))
        host.awaitPendingToneRotations()
        assertTrue("Reset rollback must retain sharedSlotsUri during Undo window", hasPersistedReadGrant(sharedSlotsUri))
        assertTrue("Reset rollback must retain replacementUri during Undo window", hasPersistedReadGrant(replacementUri))

        host.finalizeSettingsRollback(resetRollback)
        assertFalse("Shared tone URI must be released once all tone slots are cleared and finalized", hasPersistedReadGrant(sharedSlotsUri))
        assertFalse("Replacement tone URI must be released on finalized category reset", hasPersistedReadGrant(replacementUri))
        assertTrue("Tone URI still referenced by an active Local Mesh must be retained", hasPersistedReadGrant(sharedMeshUri))

        // Finalizing Local Mesh removal releases the last reference to sharedMeshUri.
        val _ = host.localMeshController.removeLocalMesh(meshEntry.id)
        host.localMeshController.finalizeLocalMeshRemoval(meshEntry.sourceUri)
        assertFalse("Shared mesh/tone URI must be released once Local Mesh reference is removed", hasPersistedReadGrant(sharedMeshUri))
    }

    @Test
    fun supersededPrefsSyncRotationReleasesBothPreviousAndSupersededToneGrantsOnFinalize() = runBlocking {
        val host = createHost("saf_superseded_prefs_sync_test")
        val uriA = "content://app.linkpoint.test.saf/superseded/a.ogg".toUri()
        val uriB = "content://app.linkpoint.test.saf/superseded/b.ogg".toUri()
        val uriC = "content://app.linkpoint.test.saf/superseded/c.ogg".toUri()
        listOf(uriA, uriB, uriC).forEach(::persistReadGrant)

        val imKey = "notify_tone_${BackgroundNotificationChannel.PRIVATE_IM.channelId}"
        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, uriA.toString())
        host.awaitPendingToneRotations()
        assertTrue(hasPersistedReadGrant(uriA))

        val queued = ArrayDeque<Runnable>()
        host.toneRotationDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                queued.addLast(block)
            }
        }

        // First prefs-sync queues rotation A -> B, then a second prefs-sync immediately supersedes it with B -> C.
        val writeB = host.writeDebugSetting(imKey, TypedPrefValue.StringVal(uriB.toString())) as DebugSettingWriteResult.Success
        val writeC = host.writeDebugSetting(imKey, TypedPrefValue.StringVal(uriC.toString())) as DebugSettingWriteResult.Success

        while (queued.isNotEmpty()) {
            queued.removeFirst().run()
        }
        host.awaitPendingToneRotations()

        host.finalizeDebugSettingRollback(writeB.rollback)
        host.finalizeDebugSettingRollback(writeC.rollback)

        assertFalse("Original tone grant A must be released once its rollback is finalized", hasPersistedReadGrant(uriA))
        assertFalse("Superseded intermediate tone grant B must be released once its rollback is finalized", hasPersistedReadGrant(uriB))
        assertTrue("Latest tone grant C must remain persisted", hasPersistedReadGrant(uriC))
    }

    @Test
    fun concurrentToneChangesAndLocalMeshRemovalDoNotRevokeActiveRollbackHold() = runBlocking {
        val host = createHost("saf_concurrent_rollback_hold_test")
        val sharedUri = "content://app.linkpoint.test.saf/concurrent/shared.ogg".toUri()
        val tempUri = "content://app.linkpoint.test.saf/concurrent/temp.ogg".toUri()
        val lslSharedUri = "content://app.linkpoint.test.saf/concurrent/lsl_shared.ogg".toUri()
        listOf(sharedUri, tempUri, lslSharedUri).forEach(::persistReadGrant)

        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, sharedUri.toString())
        host.setAppUpdatesTone(lslSharedUri.toString())
        host.awaitPendingToneRotations()

        val meshEntry = host.localMeshController.registerLocalMesh(
            displayName = "ConcurrentMesh",
            sourceBytes = minimalColladaBytes(),
            sourceFileName = "concurrent.dae",
            sourceUriString = sharedUri.toString(),
        )
        host.updateLslPreprocessorConfig {
            LslPreprocessorConfig(enabled = true, localIncludeFolderUri = lslSharedUri.toString())
        }

        val rollback = host.resetSettingsCategories(setOf(SettingsCategory.SOCIAL_AO))
        host.awaitPendingToneRotations()

        // Removing and finalizing the Local Mesh while Undo is open must NOT revoke sharedUri.
        val _ = host.localMeshController.removeLocalMesh(meshEntry.id)
        host.localMeshController.finalizeLocalMeshRemoval(meshEntry.sourceUri)
        assertTrue("LocalMesh finalize during open Undo window must not revoke held tone URI", hasPersistedReadGrant(sharedUri))

        // Concurrent tone edits during open Undo window must NOT revoke sharedUri.
        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, tempUri.toString())
        host.awaitPendingToneRotations()
        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, null)
        host.awaitPendingToneRotations()
        assertFalse("Temporary tone URI not in rollback hold must be released", hasPersistedReadGrant(tempUri))
        assertTrue("Active rollback hold must retain sharedUri across concurrent tone edits", hasPersistedReadGrant(sharedUri))

        // Finalizing rollback releases sharedUri (no longer referenced anywhere) while retaining lslSharedUri (LSL folder).
        host.finalizeSettingsRollback(rollback)
        assertFalse("Unreferenced held URI must be released on finalize", hasPersistedReadGrant(sharedUri))
        assertTrue("URI still referenced by LSL include folder must remain persisted on finalize", hasPersistedReadGrant(lslSharedUri))
    }

    private fun registerEvictionRecordingEngine(
        host: ViewerHost,
        evictedMeshIds: MutableList<UUID>,
    ): WorldRenderEngine {
        val engine = Proxy.newProxyInstance(
            WorldRenderEngine::class.java.classLoader,
            arrayOf(WorldRenderEngine::class.java),
        ) { _, method, args ->
            if (method.name == "evictMeshes" && args != null && args.isNotEmpty()) {
                @Suppress("UNCHECKED_CAST")
                val ids = args[0] as Collection<UUID>
                val _ = evictedMeshIds.addAll(ids)
            }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                Float::class.javaPrimitiveType -> 0f
                Double::class.javaPrimitiveType -> 0.0
                else -> null
            }
        } as WorldRenderEngine
        host.activeRenderEngineRegistry.register(engine, trimPriorEnginesTier = null)
        return engine
    }

    @Test
    fun runtimeTierDowngradeShrinksLocalMeshesRestoresSceneEvictsGpuAndReleasesSafGrants() {
        val host = createHost("saf_mesh_tier_downgrade_test")
        host.applyRuntimeDeviceTierReclassification(DeviceTier.STANDARD)
        val evictedGpuMeshes = ArrayList<UUID>()
        val engine = registerEvictionRecordingEngine(host, evictedGpuMeshes)
        try {
            val originalSculpt = SculptInfo(UUID.randomUUID(), LocalMeshRegistry.SCULPT_TYPE_MESH)
            val uris = (1..6).map { i -> "content://app.linkpoint.test.saf/document/tier_$i.dae".toUri() }
            uris.forEach(::persistReadGrant)
            val entries = uris.mapIndexed { idx, uri ->
                val entry = host.localMeshController.registerLocalMesh(
                    displayName = "Tier$idx",
                    sourceBytes = minimalColladaBytes(),
                    sourceFileName = "tier_$idx.dae",
                    sourceUriString = uri.toString(),
                )
                host.session.scene.putObjectLocal(
                    SimObject(
                        localId = 500L + idx,
                        fullId = UUID.randomUUID(),
                        pcode = PCode.PRIM,
                        position = Vec3(1f, 1f, 1f),
                        scale = Vec3(1f, 1f, 1f),
                        sculpt = originalSculpt,
                    ),
                )
                assertTrue(host.localMeshController.applyLocalMeshOverride(500L + idx, entry.id))
                entry
            }
            evictedGpuMeshes.clear()

            host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)

            val expectedConstrainedBytes = minOf(
                LocalMeshRegistry.CONSTRAINED_MAX_TOTAL_BYTES,
                host.memoryBudgetProfile.localMeshCacheBytes,
            )
            assertEquals(LocalMeshRegistry.CONSTRAINED_MAX_ENTRIES, host.session.localMeshes.maxEntries)
            assertEquals(expectedConstrainedBytes, host.session.localMeshes.maxTotalBytes)
            assertTrue(
                "Reclassified constrained local mesh budget must stay <= 16 MiB",
                host.session.localMeshes.maxTotalBytes <= LocalMeshRegistry.CONSTRAINED_MAX_TOTAL_BYTES,
            )
            assertEquals(LocalMeshRegistry.CONSTRAINED_MAX_ENTRIES, host.session.localMeshes.size)
            assertEquals(listOf(entries[0].id, entries[1].id), evictedGpuMeshes)
            assertEquals(originalSculpt, host.session.scene.get(500L)?.sculpt)
            assertEquals(originalSculpt, host.session.scene.get(501L)?.sculpt)
            assertFalse("Evicted mesh 0 SAF grant must be released", hasPersistedReadGrant(uris[0]))
            assertFalse("Evicted mesh 1 SAF grant must be released", hasPersistedReadGrant(uris[1]))
            assertTrue("Retained mesh 2 SAF grant must remain persisted", hasPersistedReadGrant(uris[2]))
            assertTrue("Retained mesh 5 SAF grant must remain persisted", hasPersistedReadGrant(uris[5]))
        } finally {
            host.activeRenderEngineRegistry.unregister(engine)
        }
    }

    @Test
    fun trimMemoryNormalAndAggressiveTrimLocalMeshesRestoreSceneEvictGpuAndReleaseSafGrants() {
        val host = createHost("saf_mesh_trim_memory_test")
        host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)
        val evictedGpuMeshes = ArrayList<UUID>()
        val engine = registerEvictionRecordingEngine(host, evictedGpuMeshes)
        try {
            val originalSculpt = SculptInfo(UUID.randomUUID(), LocalMeshRegistry.SCULPT_TYPE_MESH)
            val uris = (1..4).map { i -> "content://app.linkpoint.test.saf/document/trim_$i.dae".toUri() }
            uris.forEach(::persistReadGrant)
            val entries = uris.mapIndexed { idx, uri ->
                val entry = host.localMeshController.registerLocalMesh(
                    displayName = "Trim$idx",
                    sourceBytes = minimalColladaBytes(),
                    sourceFileName = "trim_$idx.dae",
                    sourceUriString = uri.toString(),
                )
                host.session.scene.putObjectLocal(
                    SimObject(
                        localId = 600L + idx,
                        fullId = UUID.randomUUID(),
                        pcode = PCode.PRIM,
                        position = Vec3(1f, 1f, 1f),
                        scale = Vec3(1f, 1f, 1f),
                        sculpt = originalSculpt,
                    ),
                )
                assertTrue(host.localMeshController.applyLocalMeshOverride(600L + idx, entry.id))
                entry
            }
            evictedGpuMeshes.clear()

            host.trimMemory(MemoryTrimTier.NORMAL)

            assertEquals(2, host.session.localMeshes.size)
            assertEquals(listOf(entries[0].id, entries[1].id), evictedGpuMeshes)
            assertEquals(originalSculpt, host.session.scene.get(600L)?.sculpt)
            assertEquals(originalSculpt, host.session.scene.get(601L)?.sculpt)
            assertFalse("Normal-trimmed mesh 0 SAF grant must be released", hasPersistedReadGrant(uris[0]))
            assertFalse("Normal-trimmed mesh 1 SAF grant must be released", hasPersistedReadGrant(uris[1]))
            assertTrue("Retained mesh 2 SAF grant must remain persisted", hasPersistedReadGrant(uris[2]))
            assertTrue("Retained mesh 3 SAF grant must remain persisted", hasPersistedReadGrant(uris[3]))

            evictedGpuMeshes.clear()
            host.trimMemory(MemoryTrimTier.AGGRESSIVE)

            assertEquals(0, host.session.localMeshes.size)
            assertEquals(listOf(entries[2].id, entries[3].id), evictedGpuMeshes)
            assertEquals(originalSculpt, host.session.scene.get(602L)?.sculpt)
            assertEquals(originalSculpt, host.session.scene.get(603L)?.sculpt)
            assertFalse("Aggressive-trimmed mesh 2 SAF grant must be released", hasPersistedReadGrant(uris[2]))
            assertFalse("Aggressive-trimmed mesh 3 SAF grant must be released", hasPersistedReadGrant(uris[3]))
        } finally {
            host.activeRenderEngineRegistry.unregister(engine)
        }
    }

    @Test
    fun registerAndReloadLocalMeshFailFastBeforeParsingOversizedSource() {
        val host = createHost("saf_mesh_fail_fast_test")
        val entry = host.localMeshController.registerLocalMesh(
            displayName = "Valid",
            sourceBytes = minimalColladaBytes(),
            sourceFileName = "valid.dae",
        )
        val _ = host.session.localMeshes.updateBudget(maxEntries = 4, maxTotalBytes = 1024L)
        val oversizedGarbage = ByteArray(2048) { 0x33 }

        val registerEx = assertThrows(LocalMeshBudgetExceededException::class.java) {
            val _ = host.localMeshController.registerLocalMesh(
                displayName = "Huge",
                sourceBytes = oversizedGarbage,
                sourceFileName = "huge.dae",
            )
        }
        assertEquals(1024L, registerEx.maxBytes)

        val reloadEx = assertThrows(LocalMeshBudgetExceededException::class.java) {
            val _ = host.localMeshController.reloadLocalMesh(
                localMeshId = entry.id,
                sourceBytes = oversizedGarbage,
                sourceFileName = "huge.dae",
            )
        }
        assertEquals(1024L, reloadEx.maxBytes)
    }

    @Test
    fun startupAndApplyRenderMemoryBudgetClampLocalMeshesToMemoryBudgetProfile() {
        val host = createHost("saf_mesh_budget_sync_test")
        val initialTierBudget = LocalMeshRegistry.budgetForTier(host.deviceTier)
        val expectedStartupBytes = minOf(
            initialTierBudget.maxTotalBytes,
            host.memoryBudgetProfile.localMeshCacheBytes,
        )
        assertEquals(expectedStartupBytes, host.session.localMeshes.maxTotalBytes)

        // Manually inflate localMeshes beyond the profile and verify applyRenderMemoryBudget clamps it back.
        val _ = host.session.localMeshes.updateBudget(
            maxEntries = LocalMeshRegistry.DEFAULT_MAX_ENTRIES,
            maxTotalBytes = LocalMeshRegistry.DEFAULT_MAX_TOTAL_BYTES * 2L,
        )
        host.applyRenderMemoryBudget(host.vramBudgetMb.value)
        val expectedAfterBudgetBytes = minOf(
            LocalMeshRegistry.budgetForTier(host.deviceTier).maxTotalBytes,
            host.memoryBudgetProfile.localMeshCacheBytes,
        )
        assertEquals(expectedAfterBudgetBytes, host.session.localMeshes.maxTotalBytes)

        // Reclassifying to CONSTRAINED must recompute memoryBudgetProfile before syncing localMeshes.
        host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)
        val expectedAfterReclassifyBytes = minOf(
            LocalMeshRegistry.CONSTRAINED_MAX_TOTAL_BYTES,
            host.memoryBudgetProfile.localMeshCacheBytes,
        )
        assertEquals(DeviceTier.CONSTRAINED, host.memoryBudgetProfile.deviceTier)
        assertEquals(expectedAfterReclassifyBytes, host.session.localMeshes.maxTotalBytes)
        assertTrue(
            "CONSTRAINED profile localMeshCacheBytes must scale below legacy 16 MiB hardcoded cap",
            host.memoryBudgetProfile.localMeshCacheBytes < LocalMeshRegistry.CONSTRAINED_MAX_TOTAL_BYTES,
        )
    }

    @Test
    fun reconcileOrphanedReadGrantsReleasesOnlyUnreferencedReadOnlyGrantsAndPreservesAllOwnersAndWriteGrants() = runBlocking {
        val host = createHost("saf_reconcile_owners_test")

        val orphanMesh1 = "content://app.linkpoint.test.saf/orphan/mesh_1.dae".toUri()
        val orphanMesh2 = "content://app.linkpoint.test.saf/orphan/mesh_2.gltf".toUri()
        val notifToneUri = "content://app.linkpoint.test.saf/tones/im_active.ogg".toUri()
        val incomingToneUri = "content://app.linkpoint.test.saf/tones/incoming_active.ogg".toUri()
        val missedToneUri = "content://app.linkpoint.test.saf/tones/missed_active.ogg".toUri()
        val updatesToneUri = "content://app.linkpoint.test.saf/tones/updates_active.ogg".toUri()
        val rollbackHeldUri = "content://app.linkpoint.test.saf/tones/rollback_held.ogg".toUri()
        val activeMeshUri = "content://app.linkpoint.test.saf/meshes/active.dae".toUri()
        val lslFolderUri = "content://app.linkpoint.test.saf/tree/lsl_includes".toUri()
        val readWriteUri = "content://app.linkpoint.test.saf/write/read_write_doc".toUri()
        val writeOnlyUri = "content://app.linkpoint.test.saf/write/write_only_doc".toUri()

        listOf(
            orphanMesh1,
            orphanMesh2,
            notifToneUri,
            incomingToneUri,
            missedToneUri,
            updatesToneUri,
            rollbackHeldUri,
            activeMeshUri,
            lslFolderUri,
        ).forEach(::persistReadGrant)
        persistWriteGrant(readWriteUri, includeRead = true)
        persistWriteGrant(writeOnlyUri, includeRead = false)

        host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, notifToneUri.toString())
        host.setIncomingVoiceCallRingtone(incomingToneUri.toString())
        host.setMissedVoiceCallTone(missedToneUri.toString())
        host.setAppUpdatesTone(updatesToneUri.toString())
        host.awaitPendingToneRotations()

        val rollbackToken = Any()
        host.safUriGrantReleaser.registerRollbackHold(rollbackToken, listOf(rollbackHeldUri.toString()))
        val _ = host.localMeshController.registerLocalMesh(
            displayName = "ActiveMesh",
            sourceBytes = minimalColladaBytes(),
            sourceFileName = "active.dae",
            sourceUriString = activeMeshUri.toString(),
        )
        host.updateLslPreprocessorConfig {
            LslPreprocessorConfig(enabled = true, localIncludeFolderUri = lslFolderUri.toString())
        }

        val releasedCount = host.safUriGrantReleaser.reconcileOrphanedReadGrants()

        assertEquals(2, releasedCount)
        assertFalse("Orphaned Local Mesh read grant 1 must be released", hasPersistedReadGrant(orphanMesh1))
        assertFalse("Orphaned Local Mesh read grant 2 must be released", hasPersistedReadGrant(orphanMesh2))
        assertTrue("Active IM notification tone grant must be retained", hasPersistedReadGrant(notifToneUri))
        assertTrue("Active incoming call ringtone grant must be retained", hasPersistedReadGrant(incomingToneUri))
        assertTrue("Active missed call tone grant must be retained", hasPersistedReadGrant(missedToneUri))
        assertTrue("Active app updates tone grant must be retained", hasPersistedReadGrant(updatesToneUri))
        assertTrue("Rollback-held tone grant must be retained", hasPersistedReadGrant(rollbackHeldUri))
        assertTrue("Active Local Mesh grant must be retained", hasPersistedReadGrant(activeMeshUri))
        assertTrue("Configured LSL include folder grant must be retained", hasPersistedReadGrant(lslFolderUri))
        assertTrue("Read+write grant must be retained", hasPersistedReadGrant(readWriteUri))
        assertTrue("Read+write grant write bit must be retained", hasPersistedWriteGrant(readWriteUri))
        assertTrue("Write-only grant must be retained", hasPersistedWriteGrant(writeOnlyUri))
        assertEquals(lslFolderUri.toString(), host.lslPreprocessorConfig.value.localIncludeFolderUri)
        assertEquals(notifToneUri.toString(), host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM])

        host.safUriGrantReleaser.releaseRollbackHold(rollbackToken)
        assertFalse("Rollback-held URI should release once hold is cleared", hasPersistedReadGrant(rollbackHeldUri))
    }

    @Test
    fun reconcileOrphanedReadGrantsContinuesAfterSecurityAndIllegalArgumentExceptions() {
        val securityFailUri = "content://app.linkpoint.test.saf/orphan/throws_security.dae".toUri()
        val illegalArgFailUri = "content://app.linkpoint.test.saf/orphan/throws_illegal_arg.dae".toUri()
        val healthyOrphan1 = "content://app.linkpoint.test.saf/orphan/healthy_1.dae".toUri()
        val healthyOrphan2 = "content://app.linkpoint.test.saf/orphan/healthy_2.dae".toUri()

        val sp = app.getSharedPreferences("saf_reconcile_error_isolation_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val attemptedUris = ArrayList<Uri>()
        val faultyApp = object : Application() {
            init {
                attachBaseContext(app)
            }

            private val fakeResolver = object : ContentResolver(app) {
                override fun getPersistedUriPermissions(): List<UriPermission> = app.contentResolver.persistedUriPermissions

                override fun releasePersistableUriPermission(uri: Uri, modeFlags: Int) {
                    val _ = attemptedUris.add(uri)
                    when (uri) {
                        securityFailUri -> throw SecurityException("provider revoked grant")
                        illegalArgFailUri -> throw IllegalArgumentException("invalid uri")
                        else -> app.contentResolver.releasePersistableUriPermission(uri, modeFlags)
                    }
                }
            }

            override fun getContentResolver(): ContentResolver = fakeResolver
            override fun getApplicationContext(): Context = app
        }

        val host = ViewerHost(
            app = faultyApp,
            prefs = Prefs(sp),
            persistenceIoDispatcher = immediateIo,
        )
        listOf(securityFailUri, healthyOrphan1, illegalArgFailUri, healthyOrphan2).forEach(::persistReadGrant)

        val releasedCount = host.safUriGrantReleaser.reconcileOrphanedReadGrants()

        assertEquals(2, releasedCount)
        assertTrue("SecurityException URI should have been attempted", securityFailUri in attemptedUris)
        assertTrue("IllegalArgumentException URI should have been attempted", illegalArgFailUri in attemptedUris)
        assertFalse("First healthy orphan must still be released", hasPersistedReadGrant(healthyOrphan1))
        assertFalse("Second healthy orphan must still be released", hasPersistedReadGrant(healthyOrphan2))
        assertTrue("Failing SecurityException URI remains untouched in shadow", hasPersistedReadGrant(securityFailUri))
        assertTrue("Failing IllegalArgumentException URI remains untouched in shadow", hasPersistedReadGrant(illegalArgFailUri))
    }

    @Test
    fun viewerHostStartupSchedulesOrphanedGrantReconciliationOnceAsyncOnIoDispatcher() = runBlocking {
        val sp = app.getSharedPreferences("saf_startup_wiring_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)

        val orphanedMeshUri = "content://app.linkpoint.test.saf/cold_launch/orphaned_mesh.dae".toUri()
        val persistedToneUri = "content://app.linkpoint.test.saf/cold_launch/active_tone.ogg".toUri()
        val persistedLslUri = "content://app.linkpoint.test.saf/tree/cold_launch_lsl".toUri()
        val persistedWriteUri = "content://app.linkpoint.test.saf/cold_launch/write_doc".toUri()

        // Simulate durable user preferences plus a Local Mesh grant leaked before process death.
        prefs.setNotificationToneUri(BackgroundNotificationChannel.PRIVATE_IM.channelId, persistedToneUri.toString())
        prefs.saveLslPreprocessorConfig(
            LslPreprocessorConfig(enabled = true, localIncludeFolderUri = persistedLslUri.toString()),
        )
        persistReadGrant(orphanedMeshUri)
        persistReadGrant(persistedToneUri)
        persistReadGrant(persistedLslUri)
        persistWriteGrant(persistedWriteUri, includeRead = true)

        val queuedIoBlocks = ArrayDeque<Runnable>()
        val recordingIoDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                queuedIoBlocks.addLast(block)
            }
        }

        val host = ViewerHost(
            app = app,
            prefs = prefs,
            persistenceIoDispatcher = recordingIoDispatcher,
        )

        // Reconciliation must be scheduled off-thread without blocking ViewerHost initialization.
        assertNotNull("Startup reconciliation job must be scheduled on ViewerHost init", host.safUriGrantReleaser.startupReconciliationJob)
        assertTrue("Orphaned grant must not be released synchronously during ViewerHost init", hasPersistedReadGrant(orphanedMeshUri))
        val initialQueuedCount = queuedIoBlocks.size
        assertTrue("Expected at least one queued I/O task from ViewerHost startup", initialQueuedCount >= 1)

        // Calling scheduleStartupReconciliation() again must be a no-op (runs once per ViewerHost instance).
        val firstJob = host.safUriGrantReleaser.startupReconciliationJob
        host.safUriGrantReleaser.scheduleStartupReconciliation()
        assertEquals(firstJob, host.safUriGrantReleaser.startupReconciliationJob)
        assertEquals(initialQueuedCount, queuedIoBlocks.size)

        // Drain the queued I/O dispatcher tasks and await completion.
        while (queuedIoBlocks.isNotEmpty()) {
            queuedIoBlocks.removeFirst().run()
        }
        firstJob?.join()

        assertFalse("Cold-launch reconciliation must release orphaned Local Mesh read grant", hasPersistedReadGrant(orphanedMeshUri))
        assertTrue("Cold-launch reconciliation must retain persisted notification tone grant", hasPersistedReadGrant(persistedToneUri))
        assertTrue("Cold-launch reconciliation must retain configured LSL include folder grant", hasPersistedReadGrant(persistedLslUri))
        assertTrue("Cold-launch reconciliation must retain write-capable grant", hasPersistedReadGrant(persistedWriteUri))
        assertTrue("Cold-launch reconciliation must retain write permission bit", hasPersistedWriteGrant(persistedWriteUri))
    }
}
