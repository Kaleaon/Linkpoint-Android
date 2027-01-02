package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying that [EepEditorDialog] pins its mode tabs and
 * action footer outside the inner scrollable slider body, resets scroll on tab switches,
 * exposes inventory Load and Save actions from Sky, Water, and Day Cycle tabs, sanitizes
 * user-facing errors, propagates [CancellationException], formats saved asset status copy with
 * the resolved asset name, and guards [EepSaveToInventoryDialog] dismissal while work is active.
 */
@RunWith(RobolectricTestRunner::class)
class EepEditorDialogRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun mountConstrainedEepEditor(
        heightDp: Int = 480,
        layout: LayoutPack = LayoutPacks.DEFAULT,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layout,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(heightDp.dp),
                ) {
                    EepEditorDialog(
                        host = app.host,
                        onDismiss = {},
                        embeddedInSheet = true,
                    )
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureConnectedSession(
        session: ViewerSession,
        caps: Map<String, String>,
        fakeHttp: Http? = null,
    ): () -> Unit {
        val stateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        val capsField = ViewerSession::class.java.getDeclaredField("_capabilities").apply { isAccessible = true }
        val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking").apply { isAccessible = true }
        val sessionIdField = ViewerSession::class.java.getDeclaredField("sessionIdBacking").apply { isAccessible = true }
        val circuitField = ViewerSession::class.java.getDeclaredField("circuit").apply { isAccessible = true }
        val httpField = ViewerSession::class.java.getDeclaredField("http").apply { isAccessible = true }

        val stateFlow = stateField.get(session) as MutableStateFlow<ConnectionState>
        val capsFlow = capsField.get(session) as MutableStateFlow<Map<String, String>>
        val invFlow = invField.get(session) as MutableStateFlow<InventoryState>

        val prevState = stateFlow.value
        val prevCaps = capsFlow.value
        val prevInv = invFlow.value
        val prevAgent = agentField.get(session)
        val prevSessionId = sessionIdField.get(session)
        val prevCircuit = circuitField.get(session)
        val prevHttp = httpField.get(session)

        val circuitScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val settingsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000056")
        agentField.set(session, UUID.fromString("11111111-1111-4111-8111-111111111111"))
        sessionIdField.set(session, UUID.randomUUID())
        circuitField.set(
            session,
            Circuit(
                scope = circuitScope,
                remote = InetSocketAddress("127.0.0.1", 9),
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            ),
        )
        invFlow.value = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                settingsFolderId to InventoryFolder(settingsFolderId, rootId, "Settings", 56, 1),
            ),
            loaded = setOf(rootId, settingsFolderId),
        )
        stateFlow.value = ConnectionState.CONNECTED
        capsFlow.value = caps
        if (fakeHttp != null) {
            httpField.set(session, fakeHttp)
        }

        return {
            httpField.set(session, prevHttp)
            capsFlow.value = prevCaps
            stateFlow.value = prevState
            invFlow.value = prevInv
            agentField.set(session, prevAgent)
            sessionIdField.set(session, prevSessionId)
            circuitField.set(session, prevCircuit)
            circuitScope.cancel()
        }
    }

    @Test
    fun modeTabsAndFooterStayPinnedWhileSkySlidersScroll() {
        mountConstrainedEepEditor(heightDp = 560)

        val skyTab = composeRule.onNodeWithTag("eep_tab_sky")
        val waterTab = composeRule.onNodeWithTag("eep_tab_water")
        val dayCycleTab = composeRule.onNodeWithTag("eep_tab_day_cycle")
        val applyButton = composeRule.onNodeWithTag("eep_apply_primary")
        val saveTrigger = composeRule.onNodeWithTag("eep_open_save_dialog_button")
        val overflowButton = composeRule.onNodeWithTag("eep_footer_overflow_button")

        val _ = skyTab.assertIsDisplayed().assertIsSelected()
        val _ = waterTab.assertIsDisplayed()
        val _ = dayCycleTab.assertIsDisplayed()
        val _ = applyButton.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = saveTrigger.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = overflowButton.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val tabBoundsBefore = skyTab.getUnclippedBoundsInRoot()
        val footerBoundsBefore = composeRule.onNodeWithTag("eep_pinned_footer").getUnclippedBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("eep_tab_body").getUnclippedBoundsInRoot()
        assertTrue(
            "Pinned footer must sit below the scrollable tab body",
            footerBoundsBefore.top >= bodyBounds.bottom - 2.dp,
        )

        // Expand Atmosphere, Clouds & IBL and scroll all the way down to the last Sky slider (17th slider).
        val _ = composeRule.onNodeWithTag("eep_accordion_atmosphere_clouds_ibl").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("eep_probe_amb").performScrollTo().assertIsDisplayed()

        // Tabs and footer must remain pinned at the exact same vertical coordinates.
        val tabBoundsAfter = skyTab.getUnclippedBoundsInRoot()
        val footerBoundsAfter = composeRule.onNodeWithTag("eep_pinned_footer").getUnclippedBoundsInRoot()
        assertEquals(tabBoundsBefore.top.value, tabBoundsAfter.top.value, 1f)
        assertEquals(footerBoundsBefore.top.value, footerBoundsAfter.top.value, 1f)
        val _ = applyButton.assertIsDisplayed()
        val _ = saveTrigger.assertIsDisplayed()
        val _ = overflowButton.assertIsDisplayed()

        // Switching to Day Cycle resets scroll so Day Cycle controls are immediately visible.
        val _ = dayCycleTab.performClick()
        val _ = composeRule.onNodeWithTag("eep_track_0").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_track_1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_day_timeline").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_day_scrub").performScrollTo().assertIsDisplayed()
        val _ = applyButton.assertIsDisplayed()
        val _ = saveTrigger.assertIsDisplayed()
        val _ = overflowButton.assertIsDisplayed()
    }

    @Test
    fun skyAndWaterTabsApplyCanonicalDefaultAccordionExpansionAndCounts() {
        mountConstrainedEepEditor(heightDp = 480)

        // Sky tab: Sun & Moon Geometry expanded (12 controls), Sunlight & Horizon (7) and Atmosphere (13) collapsed.
        val _ = composeRule.onNodeWithTag("eep_accordion_sun_moon_geometry").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_accordion_count_sun_moon_geometry", useUnmergedTree = true).assertContentDescriptionEquals("12 items")
        val _ = composeRule.onNodeWithTag("eep_sun_az").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_sun_el").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_moon_bright").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_star_bright").performScrollTo().assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("eep_accordion_sunlight_horizon").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_accordion_count_sunlight_horizon", useUnmergedTree = true).assertContentDescriptionEquals("7 items")
        composeRule.onNodeWithTag("eep_sun_r").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("eep_accordion_atmosphere_clouds_ibl").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_accordion_count_atmosphere_clouds_ibl", useUnmergedTree = true).assertContentDescriptionEquals("13 items")
        composeRule.onNodeWithTag("eep_probe_amb").assertDoesNotExist()

        // Water tab: Water Absorption & Fog expanded (5 sliders), Surface Reflections collapsed (13 controls).
        val _ = composeRule.onNodeWithTag("eep_tab_water").performClick()
        val _ = composeRule.onNodeWithTag("eep_accordion_water_absorption_fog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_accordion_count_water_absorption_fog", useUnmergedTree = true).assertContentDescriptionEquals("5 items")
        val _ = composeRule.onNodeWithTag("eep_water_r").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_underwater_mod").performScrollTo().assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("eep_accordion_surface_reflections").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_accordion_count_surface_reflections", useUnmergedTree = true).assertContentDescriptionEquals("13 items")
        composeRule.onNodeWithTag("eep_fresnel_scale").assertDoesNotExist()

        // Day Cycle tab remains uncollapsed.
        val _ = composeRule.onNodeWithTag("eep_tab_day_cycle").performClick()
        val _ = composeRule.onNodeWithTag("eep_track_0").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_track_1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_day_timeline").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_day_scrub").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_day_length").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun editingCollapsedGroupSliderShowsActiveOverrideBadgeAfterCollapsing() {
        mountConstrainedEepEditor(heightDp = 480)

        // Collapsed Sunlight & Horizon initially has no active override badge.
        composeRule.onNodeWithTag("eep_accordion_active_sunlight_horizon", useUnmergedTree = true).assertDoesNotExist()

        // Expand Sunlight & Horizon, edit Sunlight Red, then collapse again.
        val _ = composeRule.onNodeWithTag("eep_accordion_sunlight_horizon").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("eep_sun_r")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { val _ = it(1.45f) }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("eep_accordion_sunlight_horizon").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Active override badge must now appear on the collapsed header.
        val _ = composeRule.onNodeWithTag("eep_accordion_active_sunlight_horizon", useUnmergedTree = true).assertIsDisplayed()

        // Reverting via footer overflow clears the active override badge.
        val _ = composeRule.onNodeWithTag("eep_footer_overflow_button").performClick()
        val _ = composeRule.onNodeWithTag("eep_revert_local").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("eep_accordion_active_sunlight_horizon", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun compactFooterRendersSingleRowWithOverflowMenuAt480dp() {
        mountConstrainedEepEditor(heightDp = 480)

        val applyBounds = composeRule.onNodeWithTag("eep_apply_primary")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val saveBounds = composeRule.onNodeWithTag("eep_open_save_dialog_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val overflowBounds = composeRule.onNodeWithTag("eep_footer_overflow_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        // Single compact row: all three controls align horizontally on the same vertical centerline.
        assertEquals(applyBounds.top.value, saveBounds.top.value, 4f)
        val applyCenterY = (applyBounds.top.value + applyBounds.bottom.value) / 2f
        val overflowCenterY = (overflowBounds.top.value + overflowBounds.bottom.value) / 2f
        assertEquals(applyCenterY, overflowCenterY, 4f)
        assertTrue(overflowBounds.left >= saveBounds.right)

        // Secondary actions live inside the overflow menu.
        composeRule.onNodeWithTag("eep_load_inventory_button").assertDoesNotExist()
        composeRule.onNodeWithTag("eep_revert_local").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("eep_footer_overflow_button").performClick()
        val _ = composeRule.onNodeWithTag("eep_footer_overflow_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_apply_parcel").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_apply_region").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_load_inventory_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_revert_local").assertIsDisplayed()
    }

    @Test
    fun saveDialogIsReachableFromAllTabsAndDefaultsTargetToActiveTab() {
        mountConstrainedEepEditor(heightDp = 480)

        // Sky tab (initial) -> Save dialog defaults to Sky target
        val _ = composeRule.onNodeWithTag("eep_open_save_dialog_button").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("eep_save_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_asset_name_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_save_inventory_button").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("eep_save_target_sky").assertIsSelected()
        val _ = composeRule.onNodeWithTag("eep_save_target_water").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("eep_save_target_day_cycle").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("eep_save_cancel").performClick()

        // Water tab -> Save dialog defaults to Water target
        val _ = composeRule.onNodeWithTag("eep_tab_water").performClick()
        val _ = composeRule.onNodeWithTag("eep_footer_overflow_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_open_save_dialog_button").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("eep_save_target_water").assertIsSelected()
        val _ = composeRule.onNodeWithTag("eep_save_target_sky").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("eep_save_cancel").performClick()

        // Day Cycle tab -> Save dialog defaults to Day Cycle target
        val _ = composeRule.onNodeWithTag("eep_tab_day_cycle").performClick()
        val _ = composeRule.onNodeWithTag("eep_footer_overflow_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_open_save_dialog_button").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("eep_save_target_day_cycle").assertIsSelected()
        val _ = composeRule.onNodeWithTag("eep_save_target_sky").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("eep_save_cancel").performClick()
    }

    @Test
    fun metroLayoutRendersLowercasePivotHeadersAndRoleSemanticsForTrackAndSaveTargetSelectors() {
        mountConstrainedEepEditor(heightDp = 560, layout = LayoutPacks.METRO)

        val _ = composeRule.onNodeWithTag("eep_tab_day_cycle")
            .assertTextEquals("day cycle")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("eep_track_0")
            .assertIsDisplayed()
            .assertTextEquals("water")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("eep_track_1")
            .assertIsDisplayed()
            .assertTextEquals("ground")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assertHeightIsAtLeast(48.dp)

        val _ = composeRule.onNodeWithTag("eep_open_save_dialog_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("eep_save_target_day_cycle")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertTextEquals("day cycle")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("eep_save_target_sky")
            .assertIsDisplayed()
            .assertIsNotSelected()
            .assertTextEquals("sky")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("eep_save_target_water")
            .assertIsDisplayed()
            .assertIsNotSelected()
            .assertTextEquals("water")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertHeightIsAtLeast(48.dp)

        val _ = composeRule.onNodeWithTag("eep_save_target_water").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("eep_save_target_water").assertIsSelected()
        val _ = composeRule.onNodeWithTag("eep_save_target_day_cycle").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("eep_save_cancel").performClick()
    }

    @Test
    fun gridApplyErrorsAreSanitizedAndNeverLeakCapabilityNamesOrHttpStatus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val restoreMissingCap = configureConnectedSession(
            session = app.host.session,
            caps = emptyMap(),
        )
        try {
            mountConstrainedEepEditor(heightDp = 560)

            // Missing ExtEnvironment capability -> localized capability unavailable copy.
            val _ = composeRule.onNodeWithTag("eep_footer_overflow_button").performClick()
            val _ = composeRule.onNodeWithTag("eep_apply_region").performClick()
            val _ = composeRule.onNodeWithTag("eep_confirm_apply").performClick()
            composeRule.waitForIdle()

            val expectedCapUnavailable = app.getString(R.string.core_error_capability_unavailable)
            val _ = composeRule.onNodeWithTag("eep_editor_error")
                .assertIsDisplayed()
                .assertTextEquals(expectedCapUnavailable)
            assertFalse(expectedCapUnavailable.contains("ExtEnvironment"))
        } finally {
            restoreMissingCap()
        }

        val http503 = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))

            override suspend fun put(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(503, ByteArray(0))
        }
        val restoreHttpFailure = configureConnectedSession(
            session = app.host.session,
            caps = mapOf("ExtEnvironment" to "https://sim.example/cap/ExtEnvironment"),
            fakeHttp = http503,
        )
        try {
            val _ = composeRule.onNodeWithTag("eep_footer_overflow_button").performClick()
            val _ = composeRule.onNodeWithTag("eep_apply_region").performClick()
            val _ = composeRule.onNodeWithTag("eep_confirm_apply").performClick()
            composeRule.waitForIdle()

            val expectedServerError = app.getString(R.string.core_error_server_request_failed)
            val _ = composeRule.onNodeWithTag("eep_editor_error")
                .assertIsDisplayed()
                .assertTextEquals(expectedServerError)
            assertFalse(expectedServerError.contains("ExtEnvironment"))
            assertFalse(expectedServerError.contains("503"))
        } finally {
            restoreHttpFailure()
        }
    }

    @Test
    fun gridApplyCancellationPropagatesWithoutShowingErrorAndResetsWorking() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val cancellingHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))

            override suspend fun put(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = throw CancellationException("simulated grid apply cancellation")
        }
        val restore = configureConnectedSession(
            session = app.host.session,
            caps = mapOf("ExtEnvironment" to "https://sim.example/cap/ExtEnvironment"),
            fakeHttp = cancellingHttp,
        )
        try {
            mountConstrainedEepEditor(heightDp = 560)

            val _ = composeRule.onNodeWithTag("eep_footer_overflow_button").performClick()
            val _ = composeRule.onNodeWithTag("eep_apply_region").performClick()
            val _ = composeRule.onNodeWithTag("eep_confirm_apply").performClick()
            composeRule.waitForIdle()

            // CancellationException must not be swallowed into errorText, and finally must clear working.
            composeRule.onNodeWithTag("eep_editor_error").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("eep_apply_primary").assertIsEnabled()
        } finally {
            restore()
        }
    }

    @Test
    fun saveToInventoryShowsResolvedAssetNameAndFallsBackWhenBlank() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val capUrl = "https://sim.example/cap/new-file-agent-inventory"
        val uploaderUrl = "https://sim.example/cap/upload-settings"
        val createdAssetId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val createdItemId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
        val uploadHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = when (url) {
                capUrl -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "state" to "upload",
                            "uploader" to uploaderUrl,
                            "upload_price" to 0,
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                uploaderUrl -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "state" to "complete",
                            "new_asset" to createdAssetId,
                            "new_inventory_item" to createdItemId,
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                else -> HttpResponse(404, ByteArray(0))
            }

            override suspend fun put(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
        }
        val restore = configureConnectedSession(
            session = app.host.session,
            caps = mapOf("NewFileAgentInventory" to capUrl),
            fakeHttp = uploadHttp,
        )
        try {
            mountConstrainedEepEditor(heightDp = 560)

            // Custom asset name -> status banner shows asset name, never the raw UUID.
            val _ = composeRule.onNodeWithTag("eep_open_save_dialog_button").performClick()
            composeRule.onNodeWithTag("eep_asset_name_input").performTextClearance()
            composeRule.onNodeWithTag("eep_asset_name_input").performTextInput("Golden Hour")
            val _ = composeRule.onNodeWithTag("eep_save_inventory_button").performClick()
            composeRule.waitForIdle()

            val expectedCustomStatus = app.getString(R.string.world_eep_status_saved, "Golden Hour")
            val _ = composeRule.onNodeWithTag("eep_editor_status")
                .assertIsDisplayed()
                .assertTextEquals(expectedCustomStatus)
            assertFalse(expectedCustomStatus.contains(createdAssetId.toString()))

            // Whitespace-only name -> falls back to default asset name (no empty parentheses).
            val _ = composeRule.onNodeWithTag("eep_open_save_dialog_button").performClick()
            composeRule.onNodeWithTag("eep_asset_name_input").performTextClearance()
            composeRule.onNodeWithTag("eep_asset_name_input").performTextInput("   ")
            val _ = composeRule.onNodeWithTag("eep_save_inventory_button").performClick()
            composeRule.waitForIdle()

            val defaultName = app.getString(R.string.world_eep_editor_default_asset_name)
            val expectedFallbackStatus = app.getString(R.string.world_eep_status_saved, defaultName)
            val _ = composeRule.onNodeWithTag("eep_editor_status")
                .assertIsDisplayed()
                .assertTextEquals(expectedFallbackStatus)
        } finally {
            restore()
        }
    }

    @Test
    fun saveToInventoryDialogBlocksCancelAndDismissWhileWorking() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var workingState by mutableStateOf(true)
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                EepSaveToInventoryDialog(
                    host = app.host,
                    assetName = "Sunset",
                    onAssetNameChange = {},
                    saveTargetIndex = 1,
                    onSelectSaveTarget = {},
                    working = workingState,
                    onDismiss = { dismissCount++ },
                    onConfirmSave = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("eep_save_cancel").assertIsDisplayed().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("eep_save_inventory_button").assertIsDisplayed().assertIsNotEnabled()
        assertEquals(0, dismissCount)

        composeRule.runOnUiThread { workingState = false }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("eep_save_cancel").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
    }

    @Test
    fun dayCycleTabExposesFiveTrackTimelinePlaybackAndTrackToolsWith48dpTargets() {
        mountConstrainedEepEditor(heightDp = 640)

        val _ = composeRule.onNodeWithTag("eep_tab_day_cycle").performClick()
        composeRule.waitForIdle()

        // All 5 track chips are present and meet >= 48.dp touch target height.
        for (track in 0..4) {
            val _ = composeRule.onNodeWithTag("eep_track_$track")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
        }
        // Timeline card, play/pause button, and keyframe action buttons meet >= 48.dp.
        val _ = composeRule.onNodeWithTag("eep_day_timeline").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_day_play_pause").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("eep_keyframe_add").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("eep_keyframe_load").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("eep_keyframe_delete").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // Add a keyframe on the Ground track (track 1), then verify Delete becomes enabled.
        val _ = composeRule.onNodeWithTag("eep_track_1").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("eep_keyframe_add").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("eep_keyframe_delete").performScrollTo().assertIsEnabled()

        // Track operations (Clone / Load Track / Clear) and Day Offset + Track Altitudes are reachable.
        val _ = composeRule.onNodeWithTag("eep_track_clone").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("eep_track_load").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("eep_track_clear").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("eep_day_offset").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_section_track_altitudes").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun texturePickersAndCollapsibleFixedControlsWorkAcrossSkyAndWaterTabs() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val customTexId = UUID.fromString("12345678-1234-4123-8123-123456789abc")
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val texturesFolderId = UUID.fromString("00000000-0000-4000-8000-000000000002")
        val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val invFlow = invField.get(app.host.session) as MutableStateFlow<InventoryState>
        val prevInv = invFlow.value
        val prevEnv = app.host.session.environment.value
        val textureItem = InventoryItem(
            id = UUID.fromString("22222222-2222-4222-8222-222222222222"),
            parentId = texturesFolderId,
            name = "Full Moon HD",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = customTexId,
        )
        invFlow.value = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                texturesFolderId to InventoryFolder(texturesFolderId, rootId, "Textures", 0, 1),
            ),
            items = linkedMapOf(texturesFolderId to listOf(textureItem)),
            loaded = setOf(rootId, texturesFolderId),
        )
        try {
            mountConstrainedEepEditor(heightDp = 640)

            // Sky tab shows Sun Disc and Moon Disc texture picker rows with >= 48dp touch targets.
            val _ = composeRule.onNodeWithTag("eep_tex_sun").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("eep_tex_sun_pick").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("eep_tex_sun_reset").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("eep_tex_moon").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("eep_sun_scale").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("eep_moon_scale").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("eep_glow_size").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("eep_glow_focus").performScrollTo().assertIsDisplayed()

            // Independent Moon Position accordion expands to reveal moon azimuth/elevation sliders.
            composeRule.onNodeWithTag("eep_moon_az").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("eep_section_moon_position").performScrollTo().performClick()
            val _ = composeRule.onNodeWithTag("eep_moon_az").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("eep_moon_el").performScrollTo().assertIsDisplayed()

            // Cloud Noise texture picker + Advanced Cloud Controls accordion live inside Atmosphere, Clouds & IBL.
            val _ = composeRule.onNodeWithTag("eep_accordion_atmosphere_clouds_ibl").performScrollTo().performClick()
            val _ = composeRule.onNodeWithTag("eep_tex_cloud").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("eep_cloud_variance").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("eep_section_cloud_advanced").performScrollTo().performClick()
            val _ = composeRule.onNodeWithTag("eep_cloud_r").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("eep_cloud_scroll_x").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("eep_cloud_variance").performScrollTo().assertIsDisplayed()

            // Picking a Sun Disc texture opens InventoryAssetPickerSheet, updates preview, and Reset restores null.
            val _ = composeRule.onNodeWithTag("eep_tex_sun_pick").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_asset_picker_sheet").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("inventory_picker_item_${textureItem.id}").performClick()
            composeRule.waitForIdle()

            assertEquals(customTexId, app.host.session.environment.value.sample(0.0).sky.sunId)
            val _ = composeRule.onNodeWithTag("eep_tex_sun_value").assertTextEquals("Full Moon HD")

            val _ = composeRule.onNodeWithTag("eep_tex_sun_reset").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals(null, app.host.session.environment.value.sample(0.0).sky.sunId)

            // Water tab exposes Water Normal texture picker, independent 2D wave sliders, and Normal/Refraction accordion inside Surface Reflections.
            val _ = composeRule.onNodeWithTag("eep_tab_water").performClick()
            val _ = composeRule.onNodeWithTag("eep_accordion_surface_reflections").performScrollTo().performClick()
            val _ = composeRule.onNodeWithTag("eep_tex_water_normal").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("eep_tex_water_normal_pick").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("eep_tex_water_normal_reset").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("eep_wave1_x").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("eep_wave1_y").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("eep_wave2_x").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("eep_wave2_y").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("eep_scale_above").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("eep_section_water_advanced").performScrollTo().performClick()
            val _ = composeRule.onNodeWithTag("eep_normal_scale_x").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("eep_scale_above").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("eep_scale_below").performScrollTo().assertIsDisplayed()
        } finally {
            invFlow.value = prevInv
            val prevSample = prevEnv.sample(0.0)
            app.host.session.setFixedEnvironment(prevSample.sky, prevSample.water, null)
        }
    }
}
