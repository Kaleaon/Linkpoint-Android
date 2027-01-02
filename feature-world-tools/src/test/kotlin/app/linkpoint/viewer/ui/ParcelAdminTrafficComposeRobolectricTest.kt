package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.feature.worldtools.TestFeatureWorldToolsApp
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ParcelAdminTrafficComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val ownerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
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
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
        configureSession(app.host.session, sampleParcel(dwell = null))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val expected = app.getString(FeatureWorldToolsR.string.parcel_traffic_loading)
        composeRule.onNodeWithTag("parcel_traffic_value").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_prim_capacity_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_traffic_value")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals(expected)
    }

    @Test
    fun generalTabShowsFormattedIntegerTrafficWhenDwellIsPositive() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
        configureSession(app.host.session, sampleParcel(dwell = 1482.4f))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val expected = app.getString(FeatureWorldToolsR.string.parcel_traffic_label, LocaleFormatters.formatInteger(1482))
        composeRule.onNodeWithTag("parcel_traffic_value").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_prim_capacity_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_traffic_value")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals(expected)
    }

    @Test
    fun generalTabShowsZeroTrafficWhenDwellIsZero() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
        configureSession(app.host.session, sampleParcel(dwell = 0f))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val expected = app.getString(FeatureWorldToolsR.string.parcel_traffic_label, LocaleFormatters.formatInteger(0))
        composeRule.onNodeWithTag("parcel_traffic_value").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_prim_capacity_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_traffic_value")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals(expected)
    }

    @Test
    fun generalTabFallsBackToLoadingWhenDwellIsNonFiniteOrNegative() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
        configureSession(app.host.session, sampleParcel(dwell = Float.NaN))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val expected = app.getString(FeatureWorldToolsR.string.parcel_traffic_loading)
        composeRule.onNodeWithTag("parcel_traffic_value").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_prim_capacity_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_traffic_value")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals(expected)
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun narrow320DpAt2xFontScaleWrapsPrimMetricsAndAudioStatusWithoutClipping() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val parcel = sampleParcel(dwell = 1482.4f)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
        configureSession(app.host.session, parcel)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ParcelAdminScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("parcel_prim_remaining").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_prim_capacity_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val primCardBounds = composeRule.onNodeWithTag("parcel_prim_usage_card").performScrollTo().getUnclippedBoundsInRoot()
        val primUsageLabel = app.getString(FeatureWorldToolsR.string.parcel_prim_usage_label, "412", "1500")
        val areaLabel = app.getString(FeatureWorldToolsR.string.parcel_area_sqm_label, "4096")
        val primUsageBounds = composeRule.onNodeWithText(primUsageLabel).performScrollTo().assertIsDisplayed().getUnclippedBoundsInRoot()
        val areaBounds = composeRule.onNodeWithText(areaLabel).performScrollTo().assertIsDisplayed().getUnclippedBoundsInRoot()
        val remainingBounds = composeRule.onNodeWithTag("parcel_prim_remaining").performScrollTo().assertIsDisplayed().getUnclippedBoundsInRoot()
        val trafficBounds = composeRule.onNodeWithTag("parcel_traffic_value").performScrollTo().assertIsDisplayed().getUnclippedBoundsInRoot()

        for ((name, bounds) in listOf(
            "prim_usage" to primUsageBounds,
            "area" to areaBounds,
            "parcel_prim_remaining" to remainingBounds,
            "parcel_traffic_value" to trafficBounds,
        )) {
            assertTrue("Expected $name width > 0dp, got ${bounds.width}", bounds.width > 0.dp)
            assertTrue("Expected $name height > 0dp, got ${bounds.height}", bounds.height > 0.dp)
            assertTrue(
                "Expected $name right (${bounds.right}) <= card right (${primCardBounds.right})",
                bounds.right <= primCardBounds.right + 1.dp,
            )
        }
        assertFalse(
            "Expected prim usage and area not to overlap: usage=$primUsageBounds, area=$areaBounds",
            primUsageBounds.left < areaBounds.right - 0.5.dp &&
                areaBounds.left < primUsageBounds.right - 0.5.dp &&
                primUsageBounds.top < areaBounds.bottom - 0.5.dp &&
                areaBounds.top < primUsageBounds.bottom - 0.5.dp,
        )
        assertFalse(
            "Expected remaining prims and traffic not to overlap: remaining=$remainingBounds, traffic=$trafficBounds",
            remainingBounds.left < trafficBounds.right - 0.5.dp &&
                trafficBounds.left < remainingBounds.right - 0.5.dp &&
                remainingBounds.top < trafficBounds.bottom - 0.5.dp &&
                trafficBounds.top < remainingBounds.bottom - 0.5.dp,
        )

        // Switch to Media tab and verify audio stream title + status badge wrap cleanly without clipping
        composeRule.runOnUiThread {
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "media")
        }
        composeRule.waitForIdle()

        val audioCardBounds = composeRule.onNodeWithTag("parcel_audio_stream_card").performScrollTo().getUnclippedBoundsInRoot()
        val audioTitleBounds = composeRule.onNodeWithText(app.getString(FeatureWorldToolsR.string.parcel_audio_stream_card_title))
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val audioBadgeBounds = composeRule.onNodeWithTag("parcel_audio_status_badge")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        for ((name, bounds) in listOf(
            "audio_title" to audioTitleBounds,
            "parcel_audio_status_badge" to audioBadgeBounds,
        )) {
            assertTrue("Expected $name width > 0dp, got ${bounds.width}", bounds.width > 0.dp)
            assertTrue("Expected $name height > 0dp, got ${bounds.height}", bounds.height > 0.dp)
            assertTrue(
                "Expected $name right (${bounds.right}) <= audio card right (${audioCardBounds.right})",
                bounds.right <= audioCardBounds.right + 1.dp,
            )
        }
        assertFalse(
            "Expected audio title and status badge not to overlap: title=$audioTitleBounds, badge=$audioBadgeBounds",
            audioTitleBounds.left < audioBadgeBounds.right - 0.5.dp &&
                audioBadgeBounds.left < audioTitleBounds.right - 0.5.dp &&
                audioTitleBounds.top < audioBadgeBounds.bottom - 0.5.dp &&
                audioBadgeBounds.top < audioTitleBounds.bottom - 0.5.dp,
        )
    }

    @Test
    fun parcelOverviewAndObjectsTabsRender24SegmentPrimCapacityMeters() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
        configureSession(app.host.session, sampleParcel(dwell = 120f))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("parcel_prim_usage_meter").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_prim_capacity_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val expectedRatio = 412f / 1500f
        val overviewMeter = composeRule.onNodeWithTag("parcel_prim_usage_meter")
        val _ = overviewMeter.assertIsDisplayed()
        val _ = overviewMeter.assertContentDescriptionEquals(app.getString(FeatureWorldToolsR.string.parcel_prim_usage_meter_cd))
        val _ = overviewMeter.assertRangeInfoEquals(ProgressBarRangeInfo(expectedRatio, 0f..1f, 24))

        composeRule.runOnUiThread {
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "objects")
        }
        composeRule.waitForIdle()

        val objectsMeter = composeRule.onNodeWithTag("parcel_objects_prim_usage_meter")
        val _ = objectsMeter.assertIsDisplayed()
        val _ = objectsMeter.assertContentDescriptionEquals(app.getString(FeatureWorldToolsR.string.parcel_prim_usage_meter_cd))
        val _ = objectsMeter.assertRangeInfoEquals(ProgressBarRangeInfo(expectedRatio, 0f..1f, 24))
    }
}
