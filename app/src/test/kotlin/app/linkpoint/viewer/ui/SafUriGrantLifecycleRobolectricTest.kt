package app.linkpoint.viewer.ui

import android.app.Activity
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.media.RingtoneManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.LocalMeshEntry
import app.linkpoint.core.scene.MeshLodTier
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SafReadGrantOwnership
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
class SafUriGrantLifecycleRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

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

    private fun registerFileProvider(
        authority: String,
        filesByPath: Map<String, Pair<String, File>>,
        onOpen: ((Uri) -> Unit)? = null,
    ) {
        val provider = object : ContentProvider() {
            override fun onCreate(): Boolean = true

            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?,
            ): Cursor? {
                val entry = filesByPath[uri.path] ?: return null
                return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                    addRow(arrayOf<Any>(entry.first, entry.second.length()))
                }
            }

            override fun getType(uri: Uri): String = "application/octet-stream"
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

            override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? {
                onOpen?.invoke(uri)
                val entry = filesByPath[uri.path] ?: return null
                val pfd = ParcelFileDescriptor.open(entry.second, ParcelFileDescriptor.MODE_READ_ONLY)
                return AssetFileDescriptor(pfd, 0L, AssetFileDescriptor.UNKNOWN_LENGTH)
            }
        }
        provider.attachInfo(app, ProviderInfo().apply { this.authority = authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
    }

    @Test
    fun rejectedLocalMeshPickDoesNotTakePersistableGrantWhileValidPickDoes() {
        val host = createHost("saf_sheet_pick_validation_test")
        val authority = "app.linkpoint.test.mesh.pick"
        val invalidFile = File(app.cacheDir, "corrupt_mesh.dae").apply {
            writeText("not valid collada xml")
        }
        val validFile = File(app.cacheDir, "valid_mesh.dae").apply {
            writeBytes(minimalColladaBytes())
        }
        val invalidUri = "content://$authority/corrupt".toUri()
        val validUri = "content://$authority/valid".toUri()
        registerFileProvider(
            authority = authority,
            filesByPath = mapOf(
                "/corrupt" to ("corrupt_mesh.dae" to invalidFile),
                "/valid" to ("valid_mesh.dae" to validFile),
            ),
        )

        val pendingRequestCode = AtomicReference<Int?>(null)
        val testRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                pendingRequestCode.set(requestCode)
            }
        }
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = testRegistry
        }

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LocalMeshManagerSheet(
                            host = host,
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Pick invalid mesh -> fails parsing -> must NOT acquire persistable grant.
            val _ = composeRule.onNodeWithTag("local_mesh_add_button").performClick()
            composeRule.waitUntil(5_000L) { pendingRequestCode.get() != null }
            val firstReq = checkNotNull(pendingRequestCode.getAndSet(null))
            composeRule.runOnUiThread {
                val _ = testRegistry.dispatchResult(firstReq, invalidUri)
            }
            composeRule.waitUntil(5_000L) {
                host.session.localMeshes.activeEntries.value.isEmpty() &&
                    runCatching {
                        val _ = composeRule.onNodeWithTag("local_mesh_error_banner").fetchSemanticsNode()
                        true
                    }.getOrDefault(false)
            }
            assertFalse("Rejected invalid mesh pick must not persist SAF grant", hasPersistedReadGrant(invalidUri))

            // Pick valid mesh -> succeeds -> must acquire persistable grant.
            val _ = composeRule.onNodeWithTag("local_mesh_add_button").performClick()
            composeRule.waitUntil(5_000L) { pendingRequestCode.get() != null }
            val secondReq = checkNotNull(pendingRequestCode.getAndSet(null))
            composeRule.runOnUiThread {
                val _ = testRegistry.dispatchResult(secondReq, validUri)
            }
            composeRule.waitUntil(5_000L) {
                host.session.localMeshes.activeEntries.value.size == 1 && hasPersistedReadGrant(validUri)
            }
            assertTrue("Valid mesh pick must persist SAF grant", hasPersistedReadGrant(validUri))
        } finally {
            val _ = invalidFile.delete()
            val _ = validFile.delete()
        }
    }

    @Test
    fun localMeshSheetDisposalFinalizesPendingRemovalGrant() {
        val host = createHost("saf_sheet_dispose_finalize_test")
        val uri1 = "content://app.linkpoint.test.mesh.dispose/m1.dae".toUri()
        val uri2 = "content://app.linkpoint.test.mesh.dispose/m2.dae".toUri()
        app.contentResolver.takePersistableUriPermission(uri1, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        app.contentResolver.takePersistableUriPermission(uri2, Intent.FLAG_GRANT_READ_URI_PERMISSION)

        val e1: LocalMeshEntry = host.localMeshController.registerLocalMesh("M1", minimalColladaBytes(), "m1.dae", uri1.toString())
        val e2: LocalMeshEntry = host.localMeshController.registerLocalMesh("M2", minimalColladaBytes(), "m2.dae", uri2.toString())

        var showSheet by mutableStateOf(true)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showSheet) {
                    LocalMeshManagerSheet(
                        host = host,
                        onDismiss = { showSheet = false },
                        undoTimeoutMs = 60_000L,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Remove M1 -> grant retained during undo window.
        val _ = composeRule.onNodeWithTag("local_mesh_remove_${e1.id}").performClick()
        composeRule.waitForIdle()
        assertTrue("M1 grant should be retained during undo window", hasPersistedReadGrant(uri1))

        // Remove M2 -> supersedes M1 pending removal, immediately releasing M1 while retaining M2.
        val _ = composeRule.onNodeWithTag("local_mesh_remove_${e2.id}").performClick()
        composeRule.waitForIdle()
        assertFalse("Superseded pending removal M1 grant should be released", hasPersistedReadGrant(uri1))
        assertTrue("Active pending removal M2 grant should be retained", hasPersistedReadGrant(uri2))

        // Dispose sheet -> finalizes pending removal M2, releasing M2 grant.
        composeRule.runOnUiThread { showSheet = false }
        composeRule.waitForIdle()
        assertFalse("Sheet disposal must release pending removal M2 grant", hasPersistedReadGrant(uri2))
    }

    @Test
    fun highLodReplacementPersistsNewGrantReleasesOldGrantAndRetainsOwnership() {
        val host = createHost("saf_lod_high_replace_test")
        val authority = "app.linkpoint.test.mesh.lod.high.replace"
        val newHighFile = File(app.cacheDir, "lod_high_new.dae").apply {
            writeBytes(minimalColladaBytes())
        }
        val oldHighUri = "content://$authority/old_high.dae".toUri()
        val newHighUri = "content://$authority/new_high.dae".toUri()
        registerFileProvider(
            authority = authority,
            filesByPath = mapOf("/new_high.dae" to ("lod_high_new.dae" to newHighFile)),
        )
        app.contentResolver.takePersistableUriPermission(oldHighUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val entry = host.localMeshController.registerLocalMesh(
            displayName = "HighLodMesh",
            sourceBytes = minimalColladaBytes(),
            sourceFileName = "old_high.dae",
            sourceUriString = oldHighUri.toString(),
        )
        assertTrue("Initial HIGH URI grant should be persisted", hasPersistedReadGrant(oldHighUri))

        val pendingRequestCode = AtomicReference<Int?>(null)
        val testRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                pendingRequestCode.set(requestCode)
            }
        }
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = testRegistry
        }

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LocalMeshManagerSheet(
                            host = host,
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("local_mesh_lod_${entry.id}_high").performClick()
            composeRule.waitUntil(5_000L) { pendingRequestCode.get() != null }
            val reqCode = checkNotNull(pendingRequestCode.getAndSet(null))
            composeRule.runOnUiThread {
                val _ = testRegistry.dispatchResult(reqCode, newHighUri)
            }
            composeRule.waitUntil(5_000L) {
                host.session.localMeshes.activeEntries.value.singleOrNull()?.sourceUri == newHighUri.toString() &&
                    hasPersistedReadGrant(newHighUri) &&
                    !hasPersistedReadGrant(oldHighUri)
            }

            assertTrue("Valid HIGH LOD replacement must persist new SAF grant", hasPersistedReadGrant(newHighUri))
            assertFalse("Valid HIGH LOD replacement must release previous SAF grant", hasPersistedReadGrant(oldHighUri))

            var syntheticGrant: SafReadGrantOwnership.Grant? = null
            val acquisition = SafReadGrantOwnership.process.ensureLslReadGrant(
                uri = newHighUri.toString(),
                inspect = { syntheticGrant },
                takeRead = {
                    syntheticGrant = SafReadGrantOwnership.Grant(readable = true, writable = false, persistedTime = 1L)
                },
            )
            assertEquals(
                "SafReadGrantOwnership must retain new HIGH LOD URI as shared with another consumer",
                SafReadGrantOwnership.Acquisition.NEW_SHARED,
                acquisition,
            )
        } finally {
            val _ = newHighFile.delete()
        }
    }

    @Test
    fun rejectedHighLodReplacementPreservesOldGrantWithoutPersistingRejectedUri() {
        val host = createHost("saf_lod_high_reject_test")
        val authority = "app.linkpoint.test.mesh.lod.high.reject"
        val invalidHighFile = File(app.cacheDir, "lod_high_corrupt.dae").apply {
            writeText("not valid collada xml")
        }
        val oldHighUri = "content://$authority/old_high.dae".toUri()
        val invalidHighUri = "content://$authority/corrupt_high.dae".toUri()
        registerFileProvider(
            authority = authority,
            filesByPath = mapOf("/corrupt_high.dae" to ("lod_high_corrupt.dae" to invalidHighFile)),
        )
        app.contentResolver.takePersistableUriPermission(oldHighUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val entry = host.localMeshController.registerLocalMesh(
            displayName = "HighLodRejectMesh",
            sourceBytes = minimalColladaBytes(),
            sourceFileName = "old_high.dae",
            sourceUriString = oldHighUri.toString(),
        )

        val pendingRequestCode = AtomicReference<Int?>(null)
        val testRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                pendingRequestCode.set(requestCode)
            }
        }
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = testRegistry
        }

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LocalMeshManagerSheet(
                            host = host,
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("local_mesh_lod_${entry.id}_high").performClick()
            composeRule.waitUntil(5_000L) { pendingRequestCode.get() != null }
            val reqCode = checkNotNull(pendingRequestCode.getAndSet(null))
            composeRule.runOnUiThread {
                val _ = testRegistry.dispatchResult(reqCode, invalidHighUri)
            }
            composeRule.waitUntil(5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("local_mesh_error_banner").fetchSemanticsNode()
                    true
                }.getOrDefault(false)
            }

            assertTrue("Rejected HIGH LOD replacement must preserve previous SAF grant", hasPersistedReadGrant(oldHighUri))
            assertFalse("Rejected HIGH LOD replacement must not persist rejected URI grant", hasPersistedReadGrant(invalidHighUri))
            assertEquals(
                oldHighUri.toString(),
                host.session.localMeshes.activeEntries.value.single().sourceUri,
            )
        } finally {
            val _ = invalidHighFile.delete()
        }
    }

    @Test
    fun mediumLodSlotPickDoesNotPersistSafGrant() {
        val host = createHost("saf_lod_medium_pick_test")
        val authority = "app.linkpoint.test.mesh.lod.medium"
        val mediumFile = File(app.cacheDir, "lod_medium.dae").apply {
            writeBytes(minimalColladaBytes())
        }
        val oldHighUri = "content://$authority/old_high.dae".toUri()
        val mediumUri = "content://$authority/medium.dae".toUri()
        registerFileProvider(
            authority = authority,
            filesByPath = mapOf("/medium.dae" to ("lod_medium.dae" to mediumFile)),
        )
        app.contentResolver.takePersistableUriPermission(oldHighUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val entry = host.localMeshController.registerLocalMesh(
            displayName = "MediumLodMesh",
            sourceBytes = minimalColladaBytes(),
            sourceFileName = "old_high.dae",
            sourceUriString = oldHighUri.toString(),
        )

        val pendingRequestCode = AtomicReference<Int?>(null)
        val testRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                pendingRequestCode.set(requestCode)
            }
        }
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = testRegistry
        }

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LocalMeshManagerSheet(
                            host = host,
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("local_mesh_lod_${entry.id}_medium").performClick()
            composeRule.waitUntil(5_000L) { pendingRequestCode.get() != null }
            val reqCode = checkNotNull(pendingRequestCode.getAndSet(null))
            composeRule.runOnUiThread {
                val _ = testRegistry.dispatchResult(reqCode, mediumUri)
            }
            composeRule.waitUntil(5_000L) {
                val active = host.session.localMeshes.activeEntries.value.singleOrNull()
                active != null && MeshLodTier.MEDIUM in active.lodCustomFileNames
            }

            assertFalse("MEDIUM LOD slot pick must not persist a SAF grant", hasPersistedReadGrant(mediumUri))
            assertTrue("MEDIUM LOD slot pick must preserve existing HIGH SAF grant", hasPersistedReadGrant(oldHighUri))
            assertEquals(
                oldHighUri.toString(),
                host.session.localMeshes.activeEntries.value.single().sourceUri,
            )
        } finally {
            val _ = mediumFile.delete()
        }
    }

    @Test
    fun supersededAsyncTonePickReleasesDiscardedGrant() {
        val host = createHost("saf_tone_superseded_pick_test")
        val authority = "app.linkpoint.test.tone.superseded"
        val toneFile1 = File(app.cacheDir, "superseded_tone_1.ogg").apply {
            writeBytes(byteArrayOf(0x4F, 0x67, 0x67, 0x53))
        }
        val toneUri1 = "content://$authority/tone1".toUri()
        val firstOpenStarted = CountDownLatch(1)
        val allowFirstOpenToFinish = CountDownLatch(1)

        registerFileProvider(
            authority = authority,
            filesByPath = mapOf("/tone1" to ("superseded_tone_1.ogg" to toneFile1)),
            onOpen = { uri ->
                if (uri == toneUri1) {
                    firstOpenStarted.countDown()
                    val _ = allowFirstOpenToFinish.await(5L, TimeUnit.SECONDS)
                }
            },
        )

        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "tone-superseded-io-test").apply { isDaemon = true }
        }
        val ioDispatcher: CoroutineDispatcher = object : CoroutineDispatcher() {
            private val delegate = executor.asCoroutineDispatcher()
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                delegate.dispatch(context, block)
            }
        }
        val pendingRequestCode = AtomicReference<Int?>(null)
        val testRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                pendingRequestCode.set(requestCode)
            }
        }
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = testRegistry
        }

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    LinkpointTheme(palette = Palettes.byKey("ink")) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            NotificationAlertsAndTonesPanel(
                                host = host,
                                ioDispatcher = ioDispatcher,
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // First pick: custom toneUri1 (blocks in openAssetFile).
            val chooseToneNode = composeRule.onNodeWithTag("sound_notif_private_im_choose_tone")
            val _ = chooseToneNode.performScrollTo()
            val _ = chooseToneNode.performClick()
            composeRule.waitUntil(5_000L) { pendingRequestCode.get() != null }
            val firstReq = checkNotNull(pendingRequestCode.getAndSet(null))
            composeRule.runOnUiThread {
                val _ = testRegistry.dispatchResult(
                    firstReq,
                    ActivityResult(
                        Activity.RESULT_OK,
                        Intent().putExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, toneUri1),
                    ),
                )
            }
            assertTrue("First tone readability check should start", firstOpenStarted.await(5L, TimeUnit.SECONDS))

            // Second pick arrives while first is in flight: Silent (null picked URI), superseding first pick.
            val _ = chooseToneNode.performScrollTo()
            val _ = chooseToneNode.performClick()
            composeRule.waitUntil(5_000L) { pendingRequestCode.get() != null }
            val secondReq = checkNotNull(pendingRequestCode.getAndSet(null))
            composeRule.runOnUiThread {
                val _ = testRegistry.dispatchResult(
                    secondReq,
                    ActivityResult(Activity.RESULT_OK, Intent()),
                )
            }

            // Let first pick finish taking the grant and observe cancellation/generation mismatch.
            allowFirstOpenToFinish.countDown()
            composeRule.waitUntil(5_000L) {
                !hasPersistedReadGrant(toneUri1) &&
                    host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM] == Prefs.NOTIFICATION_TONE_SILENT
            }
            assertEquals(
                Prefs.NOTIFICATION_TONE_SILENT,
                host.notificationToneUris.value[BackgroundNotificationChannel.PRIVATE_IM],
            )
            assertFalse("Discarded superseded async tone pick must release its newly taken grant", hasPersistedReadGrant(toneUri1))
        } finally {
            allowFirstOpenToFinish.countDown()
            val _ = executor.shutdownNow()
            val _ = toneFile1.delete()
        }
    }

    @Test
    fun backupRestoreResetSectionDisposalFinalizesPendingResetToneGrant() {
        val host = createHost("saf_backup_section_dispose_test").apply {
            toneRotationDispatcher = Dispatchers.Unconfined
        }
        val toneUri = "content://app.linkpoint.test.backup.dispose/im.ogg".toUri()
        app.contentResolver.takePersistableUriPermission(toneUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runBlocking {
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, toneUri.toString())
            host.awaitPendingToneRotations()
        }
        assertTrue(hasPersistedReadGrant(toneUri))

        val snackbarHostState = SnackbarHostState()
        var showSection by mutableStateOf(true)
        composeRule.setContent {
            CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showSection) {
                        BackupRestoreResetSection(
                            host = host,
                            accentColor = Color.Cyan,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_backup_reset_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_backup_reset_continue_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_backup_reset_confirm_dialog").performClick()
        composeRule.waitForIdle()
        runBlocking { host.awaitPendingToneRotations() }

        assertTrue("Tone grant must remain persisted while BackupRestoreResetSection Undo snackbar is open", hasPersistedReadGrant(toneUri))

        composeRule.runOnUiThread { showSection = false }
        composeRule.waitForIdle()
        assertFalse("Disposing BackupRestoreResetSection must finalize rollback and release unreferenced tone grant", hasPersistedReadGrant(toneUri))
    }

    @Test
    fun debugSettingsScreenUndoBannerRetainsOnUndoAndFinalizesOnReplaceOrDispose() {
        val host = createHost("saf_debug_screen_lifecycle_test").apply {
            toneRotationDispatcher = Dispatchers.Unconfined
        }
        val imUri = "content://app.linkpoint.test.debug.ui/im.ogg".toUri()
        val missedUri = "content://app.linkpoint.test.debug.ui/missed.ogg".toUri()
        app.contentResolver.takePersistableUriPermission(imUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        app.contentResolver.takePersistableUriPermission(missedUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runBlocking {
            host.setNotificationTone(BackgroundNotificationChannel.PRIVATE_IM, imUri.toString())
            host.setMissedVoiceCallTone(missedUri.toString())
            host.awaitPendingToneRotations()
        }

        val imKey = "notify_tone_${BackgroundNotificationChannel.PRIVATE_IM.channelId}"
        val missedKey = "notify_tone_${Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID}"

        var showScreen by mutableStateOf(true)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showScreen) {
                    DebugSettingsScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Filter down to notification tone keys and reset PRIVATE_IM.
        composeRule.onNodeWithTag("debug_settings_search_input").performTextInput("notify_tone_")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("debug_setting_row_$imKey").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("debug_settings_editor_reset_button").performClick()
        composeRule.waitForIdle()
        runBlocking { host.awaitPendingToneRotations() }

        assertTrue("IM tone grant must stay persisted while Debug Settings Undo banner is open", hasPersistedReadGrant(imUri))

        // Tap Undo -> IM tone grant stays persisted.
        val _ = composeRule.onNodeWithTag("debug_settings_undo_button").performClick()
        composeRule.waitForIdle()
        runBlocking { host.awaitPendingToneRotations() }
        assertTrue("IM tone grant must stay persisted after tapping Undo", hasPersistedReadGrant(imUri))

        // Reset IM again, then reset missed call (superseding IM's Undo banner -> releases IM grant, retains missed grant).
        val _ = composeRule.onNodeWithTag("debug_setting_row_$imKey").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("debug_settings_editor_reset_button").performClick()
        composeRule.waitForIdle()
        runBlocking { host.awaitPendingToneRotations() }
        assertTrue("IM tone grant must stay persisted while Undo banner is open", hasPersistedReadGrant(imUri))

        val _ = composeRule.onNodeWithTag("debug_setting_row_$missedKey").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("debug_settings_editor_reset_button").performClick()
        composeRule.waitForIdle()
        runBlocking { host.awaitPendingToneRotations() }
        assertFalse("Superseded IM tone rollback must be finalized when replaced by newer edit", hasPersistedReadGrant(imUri))
        assertTrue("Active missed call tone rollback must stay persisted while Undo banner is open", hasPersistedReadGrant(missedUri))

        // Dispose screen -> finalizes remaining missed call rollback and releases its grant.
        composeRule.runOnUiThread { showScreen = false }
        composeRule.waitForIdle()
        assertFalse("Disposing DebugSettingsScreen must finalize active rollback and release grant", hasPersistedReadGrant(missedUri))
    }
}
