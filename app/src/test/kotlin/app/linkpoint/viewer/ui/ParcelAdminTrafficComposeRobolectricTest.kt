package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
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

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h533dp")
    fun narrow320Dp2xFontScaleRendersParcelPrimAndAudioHeaderRowsWithoutClipping() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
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

        val primCardBounds = composeRule.onNodeWithTag("parcel_prim_usage_card").getUnclippedBoundsInRoot()
        val usageLabel = app.getString(R.string.parcel_prim_usage_label, "412", "1500")
        val areaLabel = app.getString(R.string.parcel_area_sqm_label, "4096")

        val generalRowNodes = listOf(
            "prim_usage" to composeRule.onNodeWithText(usageLabel),
            "parcel_area" to composeRule.onNodeWithText(areaLabel),
            "parcel_prim_remaining" to composeRule.onNodeWithTag("parcel_prim_remaining"),
            "parcel_traffic_value" to composeRule.onNodeWithTag("parcel_traffic_value"),
        )
        for ((name, node) in generalRowNodes) {
            val _ = node.performScrollTo().assertIsDisplayed()
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("Expected $name width > 0.dp, got ${bounds.width}", bounds.width > 0.dp)
            assertTrue("Expected $name height > 0.dp, got ${bounds.height}", bounds.height > 0.dp)
            assertTrue(
                "Expected $name right (${bounds.right}) <= prim card right (${primCardBounds.right})",
                bounds.right <= primCardBounds.right + 0.5.dp,
            )
            assertTextNotClipped(name, node)
        }

        // Switch to Media tab and verify the audio stream card title + status badge row
        composeRule.runOnUiThread {
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "media")
        }
        composeRule.waitForIdle()

        val audioCardBounds = composeRule.onNodeWithTag("parcel_audio_stream_card")
            .performScrollTo()
            .getUnclippedBoundsInRoot()
        val audioTitleNode = composeRule.onNodeWithText(app.getString(R.string.parcel_audio_stream_card_title))
        val audioBadgeNode = composeRule.onNodeWithTag("parcel_audio_status_badge")

        for ((name, node) in listOf(
            "parcel_audio_stream_title" to audioTitleNode,
            "parcel_audio_status_badge" to audioBadgeNode,
        )) {
            val _ = node.performScrollTo().assertIsDisplayed()
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("Expected $name width > 0.dp, got ${bounds.width}", bounds.width > 0.dp)
            assertTrue("Expected $name height > 0.dp, got ${bounds.height}", bounds.height > 0.dp)
            assertTrue(
                "Expected $name right (${bounds.right}) <= audio card right (${audioCardBounds.right})",
                bounds.right <= audioCardBounds.right + 0.5.dp,
            )
            assertTextNotClipped(name, node)
        }
    }

    private fun assertTextNotClipped(
        label: String,
        node: SemanticsNodeInteraction,
    ) {
        val results = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        val invoked = action?.invoke(results) == true
        assertTrue("Expected GetTextLayoutResult action on $label", invoked)
        assertTrue("Expected TextLayoutResult on $label", results.isNotEmpty())
        val layout = results.first()
        val lastLine = layout.lineCount - 1
        assertFalse(
            "Expected $label not to ellipsize or clip horizontally " +
                "(lines=${layout.lineCount}, size=${layout.size}, " +
                "lineRight=${layout.getLineRight(lastLine)}, " +
                "didOverflowHeight=${layout.didOverflowHeight}, " +
                "ellipsized=${layout.isLineEllipsized(lastLine)})",
            layout.isLineEllipsized(lastLine) ||
                layout.didOverflowHeight ||
                layout.getLineRight(lastLine) > layout.size.width.toFloat() + 0.5f,
        )
    }
}
