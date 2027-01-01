package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelBudgetFootprint
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w840dp-h1200dp-port")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ParcelBudgetInspectorSheetFocusResetRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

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
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureWorldToolsR.string.world_parcel_budget_empty
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.logoutJob?.cancel()
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(): ViewerHost {
        val sp = app.getSharedPreferences(
            "parcel_budget_sheet_focus_${UUID.randomUUID()}",
            Context.MODE_PRIVATE,
        )
        val _ = sp.edit().clear().commit()
        return ViewerHost(app = app, prefs = Prefs(sp)).also { createdHosts += it }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply {
            isAccessible = true
        }
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    fun parcelBudgetInspectorSheetPreservesInitialFocusAndClearsOnGridSwitchOrNullScope() {
        val host = createHost()
        val agentId = UUID.fromString("33333333-4444-4555-8666-777777777777")
        val footprint = checkNotNull(ParcelBudgetFootprint.fromBitmap(ByteArray(512) { 0xFF.toByte() }))
        val gridA = Grid(
            key = "sheet_grid_a",
            label = "Sheet Grid A",
            loginUrl = "https://login.sheetgrida.example:8002/",
        )
        val gridB = Grid(
            key = "sheet_grid_b",
            label = "Sheet Grid B",
            loginUrl = "https://login.sheetgridb.example:8002/",
        )

        host.session.setActiveGrid(gridA)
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
                name = "Test Parcel",
                description = "",
                areaSqm = 65536,
                ownerId = agentId,
                maxPrims = 15000,
                totalPrims = 1,
                musicUrl = "",
                mediaUrl = "",
                budgetFootprint = footprint,
            ),
        )
        setSessionFlow(host.session, "_agentPosition", Vec3(64f, 64f, 25f))
        host.session.scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(64f, 64f, 25f),
            ),
        )
        host.setParcelBudgetFocusLocalId(101L)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelBudgetInspectorSheet(host = host)
            }
        }

        // Wait for coordinator to emit initial scope on gridA; initial X-Ray focus must be preserved.
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            host.parcelBudgetSnapshotState.value.initialized &&
                host.parcelBudgetSnapshotState.value.scope != null
        }
        composeRule.waitForIdle()
        assertEquals(101L, host.parcelBudgetFocusLocalId.value)

        // Switching to gridB changes ParcelBudgetScope.gridKey -> sheet clears stale focus.
        host.session.setActiveGrid(gridB)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            host.parcelBudgetFocusLocalId.value == null
        }
        assertNull(host.parcelBudgetFocusLocalId.value)

        // Setting a new focus on gridB then losing parcel scope (disconnect) clears focus again.
        host.setParcelBudgetFocusLocalId(101L)
        composeRule.waitForIdle()
        assertEquals(101L, host.parcelBudgetFocusLocalId.value)

        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            host.parcelBudgetFocusLocalId.value == null
        }
        assertNull(host.parcelBudgetFocusLocalId.value)
    }
}
