package app.linkpoint.viewer

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.CachedOutfitMetadata
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.data.OutfitTagFacet
import app.linkpoint.viewer.data.OutfitWearHistory
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.launch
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostBatchLookbookDeleteRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application
    private val createdHosts = mutableListOf<ViewerHost>()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
        )
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.logoutJob?.cancel()
            host.close()
        }
        createdHosts.clear()
        ViewerService.isRunning = false
        ViewerService.stopPending = false
    }

    @Test
    fun deleteOutfitLookbookEntriesAsyncRunsOnPersistenceIoDispatcherAndUpdatesEachFlowOnce() = runBlocking {
        val ioDispatchCount = AtomicInteger(0)
        val recordingIoDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                val _ = ioDispatchCount.incrementAndGet()
                block.run()
            }
        }
        val prefs = Prefs(app)
        val host = ViewerHost(
            app = app,
            prefs = prefs,
            persistenceIoDispatcher = recordingIoDispatcher,
        ).also { createdHosts += it }

        val scope = host.activeAccountKey()
        val deleteIds = (1..5).map { UUID.randomUUID() }
        val keepId = UUID.randomUUID()
        val allIds = deleteIds + keepId

        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
        try {
            for (id in allIds) {
                assertTrue(host.outfitLookbookStore.saveThumbnail(scope, id, bmp))
                val _ = host.outfitLookbookStore.setPinned(scope, id, pinned = true)
            }
        } finally {
            bmp.recycle()
        }
        host.outfitLookbookStore.saveOutfitMetadata(
            scope,
            allIds.mapIndexed { idx, id ->
                CachedOutfitMetadata(folderId = id, name = "Look $idx", itemCount = 0)
            },
        )

        host.pinnedOutfitIds.value = allIds.toSet()
        host.outfitTagsByFolder.value = allIds.associateWith { listOf(OutfitTag(OutfitTagFacet.STYLE, "casual")) }
        host.outfitColorsByFolder.value = allIds.associateWith { listOf(Color.RED) }
        host.outfitWearHistoryByFolder.value = allIds.associateWith { OutfitWearHistory(wearCount = 1, lastWornAtMs = 1_000L) }
        val initialRevision = host.outfitThumbnailRevision.value

        val pinnedEmissions = AtomicInteger(0)
        val tagsEmissions = AtomicInteger(0)
        val colorsEmissions = AtomicInteger(0)
        val historyEmissions = AtomicInteger(0)
        val revisionEmissions = AtomicInteger(0)

        val collectors = listOf(
            launch(Dispatchers.Unconfined) {
                var first = true
                host.pinnedOutfitIds.collect {
                    if (first) first = false else pinnedEmissions.incrementAndGet()
                }
            },
            launch(Dispatchers.Unconfined) {
                var first = true
                host.outfitTagsByFolder.collect {
                    if (first) first = false else tagsEmissions.incrementAndGet()
                }
            },
            launch(Dispatchers.Unconfined) {
                var first = true
                host.outfitColorsByFolder.collect {
                    if (first) first = false else colorsEmissions.incrementAndGet()
                }
            },
            launch(Dispatchers.Unconfined) {
                var first = true
                host.outfitWearHistoryByFolder.collect {
                    if (first) first = false else historyEmissions.incrementAndGet()
                }
            },
            launch(Dispatchers.Unconfined) {
                var first = true
                host.outfitThumbnailRevision.collect {
                    if (first) first = false else revisionEmissions.incrementAndGet()
                }
            },
        )

        ioDispatchCount.set(0)
        host.deleteOutfitLookbookEntriesAsync(deleteIds)
        collectors.forEach { it.cancel() }

        assertEquals("Expected deleteOutfits to dispatch once onto persistenceIoDispatcher", 1, ioDispatchCount.get())
        assertEquals("pinnedOutfitIds must emit once", 1, pinnedEmissions.get())
        assertEquals("outfitTagsByFolder must emit once", 1, tagsEmissions.get())
        assertEquals("outfitColorsByFolder must emit once", 1, colorsEmissions.get())
        assertEquals("outfitWearHistoryByFolder must emit once", 1, historyEmissions.get())
        assertEquals("outfitThumbnailRevision must emit once", 1, revisionEmissions.get())

        assertEquals(setOf(keepId), host.pinnedOutfitIds.value)
        assertEquals(setOf(keepId), host.outfitTagsByFolder.value.keys)
        assertEquals(setOf(keepId), host.outfitColorsByFolder.value.keys)
        assertEquals(setOf(keepId), host.outfitWearHistoryByFolder.value.keys)
        assertEquals(initialRevision + 1L, host.outfitThumbnailRevision.value)

        for (deletedId in deleteIds) {
            assertFalse(host.outfitLookbookStore.hasThumbnail(scope, deletedId))
        }
        assertTrue(host.outfitLookbookStore.hasThumbnail(scope, keepId))
        assertEquals(listOf(keepId), host.outfitLookbookStore.loadOutfitMetadata(scope).map { it.folderId })
    }
}
