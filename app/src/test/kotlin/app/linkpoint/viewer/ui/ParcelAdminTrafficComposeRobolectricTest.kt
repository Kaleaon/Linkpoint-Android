package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ParcelAdminTrafficComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val ownerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureSession(
        session: ViewerSession,
        parcel: ParcelInfo,
    ) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, ownerId)

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, UUID.randomUUID())

        val parcelField = ViewerSession::class.java.getDeclaredField("_parcel")
        parcelField.isAccessible = true
        (parcelField.get(session) as MutableStateFlow<ParcelInfo?>).value = parcel

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", 9002),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuitField.set(session, activeCircuit)
    }

    private fun sampleParcel(dwell: Float?): ParcelInfo = ParcelInfo(
        localId = 10,
        name = "Sunset Harbor Plaza",
        description = "Waterfront plaza",
        areaSqm = 4096,
        ownerId = ownerId,
        maxPrims = 1500,
        totalPrims = 412,
        ownerPrims = 240,
        groupPrims = 128,
        otherPrims = 44,
        tempPrims = 0,
        musicUrl = "",
        mediaUrl = "",
        parcelFlags = ParcelFlags.ALLOW_FLY,
        dwell = dwell,
    )

    @Test
    fun generalTabShowsLoadingTrafficWhenDwellIsNull() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
        configureSession(app.host.session, sampleParcel(dwell = null))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val expected = app.getString(R.string.parcel_traffic_loading)
        val _ = composeRule.onNodeWithTag("parcel_traffic_value")
            .assertIsDisplayed()
            .assertTextEquals(expected)
    }

    @Test
    fun generalTabShowsFormattedIntegerTrafficWhenDwellIsPositive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
        configureSession(app.host.session, sampleParcel(dwell = 1482.4f))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val expected = app.getString(R.string.parcel_traffic_label, LocaleFormatters.formatInteger(1482))
        val _ = composeRule.onNodeWithTag("parcel_traffic_value")
            .assertIsDisplayed()
            .assertTextEquals(expected)
    }

    @Test
    fun generalTabShowsZeroTrafficWhenDwellIsZero() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
        configureSession(app.host.session, sampleParcel(dwell = 0f))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val expected = app.getString(R.string.parcel_traffic_label, LocaleFormatters.formatInteger(0))
        val _ = composeRule.onNodeWithTag("parcel_traffic_value")
            .assertIsDisplayed()
            .assertTextEquals(expected)
    }

    @Test
    fun generalTabFallsBackToLoadingWhenDwellIsNonFiniteOrNegative() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
        configureSession(app.host.session, sampleParcel(dwell = Float.NaN))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val expected = app.getString(R.string.parcel_traffic_loading)
        val _ = composeRule.onNodeWithTag("parcel_traffic_value")
            .assertIsDisplayed()
            .assertTextEquals(expected)
    }
}
