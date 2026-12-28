package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class AlphaBodyMapSheetComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun bomLayerManagerExposesBothAlphaBodyMapAndSketchpadButtons() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BomLayerManagerTab(host = app.host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("bom_open_alpha_body_map_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("bom_open_sketchpad_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun alphaBodyMapSheetPresetsTogglesPreviewAndDismissClearWork() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var lastPushedMasks: Map<Int, J2kImage> = emptyMap()
        val clearCount = AtomicInteger(0)
        val dismissCount = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = { val _ = dismissCount.incrementAndGet() },
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = { masks -> lastPushedMasks = masks },
                    onClearAlphaPreviewMasks = { val _ = clearCount.incrementAndGet() },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("alpha_body_map_close").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("alpha_body_map_undo").assertIsNotEnabled()
        composeRule.onNodeWithTag("alpha_body_map_redo").assertIsNotEnabled()
        composeRule.onNodeWithTag("alpha_body_map_view_front").assertIsSelected().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("alpha_body_map_view_back").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("alpha_body_map_mirror_toggle").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("alpha_body_map_reset").assertIsNotEnabled().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("alpha_body_map_save_wear").assertIsNotEnabled().assertHeightIsAtLeast(48.dp)

        // Tap Hide Feet preset -> only LOWER_ALPHA is pushed to live preview
        composeRule.onNodeWithTag("alpha_body_map_preset_hide_feet").performClick()
        composeRule.waitForIdle()
        assertEquals(setOf(AvatarTextureSlots.LOWER_ALPHA), lastPushedMasks.keys)
        composeRule.onNodeWithTag("alpha_body_map_undo").assertIsEnabled()
        composeRule.onNodeWithTag("alpha_body_map_reset").assertIsEnabled()
        composeRule.onNodeWithText("Lower Alpha", substring = true).assertIsDisplayed()

        // Toggle Eyes Alpha full-channel chip -> LOWER_ALPHA + EYES_ALPHA
        composeRule.onNodeWithTag("alpha_body_map_channel_eyes").performClick()
        composeRule.waitForIdle()
        assertEquals(
            setOf(AvatarTextureSlots.LOWER_ALPHA, AvatarTextureSlots.EYES_ALPHA),
            lastPushedMasks.keys,
        )

        // Switch to Back view
        composeRule.onNodeWithTag("alpha_body_map_view_back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_view_back").assertIsSelected()

        // Close sheet -> clears ephemeral previews and triggers onDismiss
        val clearsBeforeClose = clearCount.get()
        composeRule.onNodeWithTag("alpha_body_map_close").performClick()
        composeRule.waitForIdle()
        assertTrue("Expected ephemeral previews to clear on close", clearCount.get() > clearsBeforeClose)
        assertEquals(1, dismissCount.get())
    }

    @Test
    fun alphaBodyMapSheetExposesHeadingsAccordionAndAllTwentyZoneToggles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var lastPushedMasks: Map<Int, J2kImage> = emptyMap()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = {},
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = { masks -> lastPushedMasks = masks },
                    onClearAlphaPreviewMasks = { lastPushedMasks = emptyMap() },
                )
            }
        }
        composeRule.waitForIdle()

        // Sheet title exposes Heading semantics
        composeRule.onNodeWithTag("alpha_body_map_title")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

        // Silhouette Canvas contentDescription summarizes view and hidden zone count
        val initialCanvasCd = composeRule.onNodeWithTag("alpha_body_map_canvas")
            .fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
            .joinToString(" ")
        assertTrue("Expected Front view in canvas description: $initialCanvasCd", initialCanvasCd.contains("Front"))
        assertTrue("Expected zero-zone summary in canvas description: $initialCanvasCd", initialCanvasCd.contains("No zones hidden"))

        // Full-channel EYES and HAIR chips expose Role.Checkbox + ToggleableState
        listOf("eyes", "hair").forEach { channel ->
            composeRule.onNodeWithTag("alpha_body_map_channel_$channel")
                .performScrollTo()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
                .assertHeightIsAtLeast(48.dp)
        }

        // Body-zone accordion starts collapsed and expands on click
        composeRule.onNodeWithTag("alpha_body_map_zones_accordion_header")
            .performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_zones_accordion_header")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))

        // Channel group labels expose Heading semantics
        listOf("head", "upper", "lower").forEach { channel ->
            composeRule.onNodeWithTag("alpha_body_map_zone_group_$channel")
                .performScrollTo()
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        }

        // All 20 AlphaBodyZone entries expose Checkbox role, ToggleableState, and >= 48dp height
        assertEquals(20, AlphaBodyZone.entries.size)
        AlphaBodyZone.entries.forEach { zone ->
            composeRule.onNodeWithTag("alpha_body_map_zone_${zone.name.lowercase()}")
                .performScrollTo()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Visible"))
                .assertHeightIsAtLeast(48.dp)
        }

        // Toggle HEAD zone -> pushes HEAD_ALPHA and updates undo/redo state
        composeRule.onNodeWithTag("alpha_body_map_zone_head")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_zone_head")
            .assertIsOn()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Hidden"))
        assertEquals(setOf(AvatarTextureSlots.HEAD_ALPHA), lastPushedMasks.keys)
        composeRule.onNodeWithTag("alpha_body_map_undo").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_zone_head").assertIsOff()
        composeRule.onNodeWithTag("alpha_body_map_redo").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_zone_head").assertIsOn()

        // Toggle FOOT_L with Mirror L/R enabled (default) -> toggles both FOOT_L and FOOT_R
        composeRule.onNodeWithTag("alpha_body_map_zone_foot_l")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_zone_foot_l").assertIsOn()
        composeRule.onNodeWithTag("alpha_body_map_zone_foot_r").assertIsOn()
        assertEquals(
            setOf(AvatarTextureSlots.HEAD_ALPHA, AvatarTextureSlots.LOWER_ALPHA),
            lastPushedMasks.keys,
        )

        // Disable Mirror L/R and toggle FOOT_L -> only FOOT_L turns off while FOOT_R stays on
        composeRule.onNodeWithTag("alpha_body_map_mirror_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_zone_foot_l")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_zone_foot_l").assertIsOff()
        composeRule.onNodeWithTag("alpha_body_map_zone_foot_r").assertIsOn()
    }

    @Test
    fun alphaBodyMapSaveDialogExposesPoliteFeeLiveRegionAndRadioGroupSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val wornAlphaId = UUID.fromString("11111111-2222-4333-8444-555555555555")
        val quoteDeferred = CompletableDeferred<AssetUploadQuote?>()

        setSessionState(session, ConnectionState.CONNECTED)
        setWornWearables(
            session,
            mapOf(
                WearableType.ALPHA to listOf(
                    WornWearable(
                        wearableType = WearableType.ALPHA,
                        itemId = wornAlphaId,
                        name = "Existing Alpha",
                    ),
                ),
            ),
        )
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AlphaBodyMapSheet(
                        host = app.host,
                        onDismiss = {},
                        initialState = AlphaBodyMapState(hiddenZones = setOf(AlphaBodyZone.HEAD)),
                        previewDispatcher = Dispatchers.Unconfined,
                        onPushAlphaPreviewMasks = {},
                        onClearAlphaPreviewMasks = {},
                        requestUploadQuoteAction = { quoteDeferred.await() },
                        canOverwriteWornAlpha = { it == wornAlphaId },
                    )
                }
            }
            composeRule.waitForIdle()

            // Open the save confirmation dialog
            composeRule.onNodeWithTag("alpha_body_map_save_wear")
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()

            // Loading state: persistent fee container exposes LiveRegionMode.Polite
            composeRule.onNodeWithTag("alpha_body_map_confirm_cost_status")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            val loadingAnnouncement = composeRule.onNodeWithTag("alpha_body_map_confirm_cost_status")
                .fetchSemanticsNode()
                .config[SemanticsProperties.ContentDescription]
                .joinToString(" ")
            assertTrue("Expected loading fee status, got: $loadingAnnouncement", loadingAnnouncement.contains("Checking upload fee"))

            // Resolve fee quote -> same persistent container remains LiveRegionMode.Polite with resolved fee
            val _ = quoteDeferred.complete(
                AssetUploadQuote(
                    assetType = "texture",
                    inventoryType = "texture",
                    assetTypeCode = 0,
                    invTypeCode = 0,
                    folderId = UUID(0L, 1L),
                    name = "alpha_mask_quote",
                    description = "",
                    nextOwnerMask = 0,
                    uploaderUrl = "https://example.invalid/upload",
                    uploadPrice = 10,
                ),
            )
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("alpha_body_map_confirm_cost_status")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            val resolvedAnnouncement = composeRule.onNodeWithTag("alpha_body_map_confirm_cost_status")
                .fetchSemanticsNode()
                .config[SemanticsProperties.ContentDescription]
                .joinToString(" ")
            assertTrue("Expected resolved fee L$10, got: $resolvedAnnouncement", resolvedAnnouncement.contains("L$10"))

            // Save-mode group exposes SelectableGroup and both chips expose Role.RadioButton
            composeRule.onNodeWithTag("alpha_body_map_save_mode_group")
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
            composeRule.onNodeWithTag("alpha_body_map_mode_new_copy")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assertIsSelected()
                .assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag("alpha_body_map_mode_overwrite")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assertIsNotSelected()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("alpha_body_map_mode_overwrite").assertIsSelected()
            composeRule.onNodeWithTag("alpha_body_map_mode_new_copy").assertIsNotSelected()
        } finally {
            setSessionState(session, ConnectionState.DISCONNECTED)
            setWornWearables(session, emptyMap())
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setWornWearables(session: ViewerSession, value: Map<WearableType, List<WornWearable>>) {
        val storeField = ViewerSession::class.java.getDeclaredField("wornWearablesStore")
        storeField.isAccessible = true
        val store = storeField.get(session)
        val flowField = store.javaClass.getDeclaredField("_wornWearables")
        flowField.isAccessible = true
        val flow = flowField.get(store) as MutableStateFlow<Map<WearableType, List<WornWearable>>>
        flow.value = value
    }
}
