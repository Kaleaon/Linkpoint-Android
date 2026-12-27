package app.linkpoint.viewer

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.UriPermission
import android.net.Uri
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.scene.LocalMeshBudgetExceededException
import app.linkpoint.core.scene.LocalMeshRegistry
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.putObjectLocal
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.world.WorldRenderEngine
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SafUriGrantReleaserRobolectricTest {
    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        clearAllPersistedUriPermissions()
    }

    @After
    fun tearDown() {
        clearAllPersistedUriPermissions()
    }

    private fun clearAllPersistedUriPermissions() {
        val cr = app.contentResolver
        for (perm in cr.persistedUriPermissions.toList()) {
            val _ = runCatching {
                cr.releasePersistableUriPermission(perm.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    private fun createHost(prefsName: String): ViewerHost {
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    private fun persistReadGrant(uri: Uri) {
        app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    private fun hasPersistedReadGrant(uri: Uri): Boolean = app.contentResolver.persistedUriPermissions.any { perm ->
        perm.uri == uri && perm.isReadPermission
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

            assertEquals(LocalMeshRegistry.CONSTRAINED_MAX_ENTRIES, host.session.localMeshes.maxEntries)
            assertEquals(LocalMeshRegistry.CONSTRAINED_MAX_TOTAL_BYTES, host.session.localMeshes.maxTotalBytes)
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
}
