package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.LandResourcesReport
import app.linkpoint.core.model.LandScriptObjectEntry
import app.linkpoint.core.model.ParcelBudgetFootprint
import app.linkpoint.core.model.ParcelBudgetScope
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.ScriptResourceSummary
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.saveCustomGrids
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostParcelBudgetGridIsolationRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application
    private val createdHosts = mutableListOf<ViewerHost>()

    private val customGridA = Grid(
        key = "custom_budget_grid_a",
        label = "Custom Budget Grid A",
        loginUrl = "https://login.budgetgrida.example:8002/",
    )

    private val customGridB = Grid(
        key = "custom_budget_grid_b",
        label = "Custom Budget Grid B",
        loginUrl = "https://login.budgetgridb.example:8002/",
    )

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

    private fun createHost(name: String): ViewerHost {
        val sp = app.getSharedPreferences(
            "parcel_budget_grid_isolation_${name}_${UUID.randomUUID()}",
            Context.MODE_PRIVATE,
        )
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        prefs.saveCustomGrids(listOf(customGridA, customGridB))
        return ViewerHost(app = app, prefs = prefs).also { createdHosts += it }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply {
            isAccessible = true
        }
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun seedActiveParcelBudgetState(host: ViewerHost, grid: Grid): ParcelBudgetScope {
        val agentId = UUID.fromString("22222222-3333-4444-8555-666666666666")
        val footprint = checkNotNull(ParcelBudgetFootprint.fromBitmap(ByteArray(512) { 0xFF.toByte() }))
        host.session.setActiveGrid(grid)
        val selfIdField = ViewerSession::class.java.getDeclaredField("agentIdBacking").apply {
            isAccessible = true
        }
        selfIdField.set(host.session, agentId)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_region",
            RegionInfo(name = "Sandbox", access = 13, handle = 1_000_000L),
        )
        setSessionFlow(
            host.session,
            "_parcel",
            ParcelInfo(
                localId = 1,
                name = "Full Parcel",
                description = "",
                areaSqm = 65536,
                ownerId = agentId,
                maxPrims = 15000,
                totalPrims = 5,
                musicUrl = "",
                mediaUrl = "",
                budgetFootprint = footprint,
            ),
        )
        setSessionFlow(host.session, "_agentPosition", Vec3(128f, 128f, 25f))

        val scope = checkNotNull(host.session.currentParcelBudgetScope())
        assertEquals(GridCacheKey.fromGrid(grid), scope.gridKey)

        val report = LandResourcesReport(
            summary = ScriptResourceSummary(
                usedMemoryBytes = 64L * 1024L,
                availableMemoryBytes = 1024L * 1024L,
                usedUrls = 1,
                availableUrls = 10,
            ),
            objects = listOf(
                LandScriptObjectEntry(
                    objectId = UUID.randomUUID(),
                    name = "Scripted Cube",
                    ownerId = agentId,
                    memoryBytes = 64L * 1024L,
                    urls = 1,
                ),
            ),
        )
        host.updateParcelLandResourcesReport(scope, report)
        host.setParcelBudgetFocusLocalId(4242L)
        assertNotNull(host.parcelLandResourcesReport.value)
        assertEquals(4242L, host.parcelBudgetFocusLocalId.value)
        return scope
    }

    @Test
    fun logoutGridSwitchAndCacheClearsResetParcelBudgetReportAndFocusLocalId() = runBlocking {
        val host = createHost("lifecycle_resets")
        host.switchActiveGridCacheLocked(customGridA)

        // 1. clearSessionTransientStateImpl (logout / disconnect)
        val _ = seedActiveParcelBudgetState(host, customGridA)
        host.clearSessionTransientStateImpl(userInitiated = true)
        assertNull(
            "clearSessionTransientStateImpl must clear parcelLandResourcesReport",
            host.parcelLandResourcesReport.value,
        )
        assertNull(
            "clearSessionTransientStateImpl must clear parcelBudgetFocusLocalId",
            host.parcelBudgetFocusLocalId.value,
        )

        // 2. switchActiveGridCacheLocked
        val _ = seedActiveParcelBudgetState(host, customGridA)
        host.switchActiveGridCacheLocked(customGridB)
        assertNull(
            "switchActiveGridCacheLocked must clear parcelLandResourcesReport",
            host.parcelLandResourcesReport.value,
        )
        assertNull(
            "switchActiveGridCacheLocked must clear parcelBudgetFocusLocalId",
            host.parcelBudgetFocusLocalId.value,
        )

        // 3. clearActiveGridCachesLocked
        val _ = seedActiveParcelBudgetState(host, customGridB)
        host.clearActiveGridCachesLocked()
        assertNull(
            "clearActiveGridCachesLocked must clear parcelLandResourcesReport",
            host.parcelLandResourcesReport.value,
        )
        assertNull(
            "clearActiveGridCachesLocked must clear parcelBudgetFocusLocalId",
            host.parcelBudgetFocusLocalId.value,
        )

        // 4. clearAllGridCachesLocked
        val _ = seedActiveParcelBudgetState(host, customGridB)
        host.clearAllGridCachesLocked()
        assertNull(
            "clearAllGridCachesLocked must clear parcelLandResourcesReport",
            host.parcelLandResourcesReport.value,
        )
        assertNull(
            "clearAllGridCachesLocked must clear parcelBudgetFocusLocalId",
            host.parcelBudgetFocusLocalId.value,
        )
    }
}
