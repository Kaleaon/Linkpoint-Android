package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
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

/**
 * Behavioral Compose contract tests for the canonical `parcelEstateAdmin` accordion contract.
 * Verifies default-expanded vs default-collapsed state and confirms paired Apply / destructive
 * buttons remain unreachable until their owning accordion is expanded.
 */
@RunWith(RobolectricTestRunner::class)
class ParcelEstateAccordionContractComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val ownerId = UUID.fromString("11111111-2222-3333-4444-555555555555")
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
        region: RegionInfo? = null,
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

        if (region != null) {
            val regionField = ViewerSession::class.java.getDeclaredField("_region")
            regionField.isAccessible = true
            (regionField.get(session) as MutableStateFlow<RegionInfo?>).value = region
        }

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

    private fun sampleParcel(): ParcelInfo = ParcelInfo(
        localId = 18,
        name = "Harbor Terrace",
        description = "Waterfront community parcel",
        areaSqm = 4096,
        ownerId = ownerId,
        maxPrims = 1500,
        totalPrims = 960,
        ownerPrims = 600,
        groupPrims = 240,
        otherPrims = 120,
        tempPrims = 0,
        musicUrl = "https://stream.example.invalid/live.mp3",
        mediaUrl = "https://media.example.invalid/screen.html",
        parcelFlags = ParcelFlags.ALLOW_FLY or ParcelFlags.DENY_ANONYMOUS,
    )

    @Test
    fun parcelGeneralTabKeepsHeroExpandedAndCollapsesPrimCapacityAndOwnershipByDefault() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
        configureSession(app.host.session, sampleParcel())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        // parcel_hero stays expanded by default
        val _ = composeRule.onNodeWithTag("parcel_hero_description").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_hero_actions_row").assertIsDisplayed()

        // parcel_prim_capacity starts collapsed with body controls hidden until toggled
        val _ = composeRule.onNodeWithTag("parcel_prim_capacity_accordion").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_prim_remaining").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_return_others").assertDoesNotExist()

        // parcel_ownership_access starts collapsed with body tiles hidden until toggled
        val _ = composeRule.onNodeWithTag("parcel_ownership_access_accordion").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_ownership_owner").assertDoesNotExist()

        // Expanding each accordion reveals its body and paired actions
        val _ = composeRule.onNodeWithTag("parcel_prim_capacity_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_prim_remaining").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_return_others").performScrollTo().assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("parcel_ownership_access_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_ownership_owner").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun parcelMediaTabKeepsAudioStreamExpandedAndCollapsesSharedMediaByDefault() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "media")
        configureSession(app.host.session, sampleParcel())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        // parcel_media_stream stays expanded by default
        val _ = composeRule.onNodeWithTag("parcel_audio_stream_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_audio_play_stop").assertIsDisplayed()

        // parcel_shared_media starts collapsed until toggled
        val _ = composeRule.onNodeWithTag("parcel_shared_media_accordion").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_media_url_input").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_reload_shared_media").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("parcel_shared_media_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_media_url_input").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_reload_shared_media").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun parcelAccessTabCollapsesAccountVerificationGatesAndKeepsApplyInsideBody() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "access")
        configureSession(app.host.session, sampleParcel())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        // Account verification gates start collapsed with Apply button inside the accordion body
        val _ = composeRule.onNodeWithTag("parcel_access_gates_accordion").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_access_deny_anonymous_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_access_gates_apply").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("parcel_access_gates_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_access_deny_anonymous_switch").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_access_gates_apply").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun estateToolsSectionCollapsesRegionRestartDangerActionsByDefault() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val parcel = sampleParcel()
        val region = RegionInfo(
            name = "Harbor Sim",
            access = 21,
            handle = 1L,
            simOwner = ownerId,
            isEstateManager = true,
        )
        configureSession(app.host.session, parcel, region = region)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstateToolsSection(
                        host = app.host,
                        parcel = parcel,
                        onFeedback = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // estate_danger_actions starts collapsed with destructive restart buttons hidden until toggled
        val _ = composeRule.onNodeWithTag("estate_tools_danger_actions_accordion").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("estate_restart_btn").assertDoesNotExist()
        composeRule.onNodeWithTag("estate_cancel_restart_btn").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("estate_tools_danger_actions_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_restart_btn").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_cancel_restart_btn").performScrollTo().assertIsDisplayed()
    }
}
