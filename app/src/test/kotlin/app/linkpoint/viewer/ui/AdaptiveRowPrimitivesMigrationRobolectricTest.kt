package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.GroupTitleRegionRulesSnapshot
import app.linkpoint.viewer.data.MerchantReplyTemplate
import app.linkpoint.viewer.data.RentLeaseRecord
import app.linkpoint.viewer.data.ScriptCompileOutcome
import app.linkpoint.viewer.data.ScriptRevision
import app.linkpoint.viewer.data.ScriptRevisionKind
import app.linkpoint.viewer.data.TenantLeaseRecord
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Robolectric layout invariant tests verifying that all migrated adaptive action rows,
 * label-and-control reflow rows, `CameraTrackpadPane` with `VehicleCockpitOverlay`, and
 * `ThemedClickableSurface` 48dp minimum height enforcement maintain zero
 * `min_touch_target`, `collapsed_node`, or `text_mid_word_wrap` violations at `320dp` width
 * across `1.0x`, `1.5x`, and `2.0x` font scales.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h533dp")
class AdaptiveRowPrimitivesMigrationRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val guardedRules = setOf(
        LayoutInvariantRule.MIN_TOUCH_TARGET,
        LayoutInvariantRule.COLLAPSED_NODE,
        LayoutInvariantRule.TEXT_MID_WORD_WRAP,
    )

    @After
    fun resetFontScale() {
        RuntimeEnvironment.setFontScale(1.0f)
    }

    @Test
    fun shouldUseRowForCameraTrackpadPaneStacksWithVehicleCockpitOnPhones() {
        assertFalse(
            shouldUseRowForCameraTrackpadPane(
                maxWidth = 320.dp,
                vehicleCockpitActive = true,
                effectiveFontScale = 1.0f,
            ),
        )
        assertFalse(
            shouldUseRowForCameraTrackpadPane(
                maxWidth = 360.dp,
                vehicleCockpitActive = true,
                effectiveFontScale = 1.0f,
            ),
        )
        assertTrue(
            shouldUseRowForCameraTrackpadPane(
                maxWidth = 480.dp,
                vehicleCockpitActive = true,
                effectiveFontScale = 1.0f,
            ),
        )
        assertFalse(
            shouldUseRowForCameraTrackpadPane(
                maxWidth = 480.dp,
                vehicleCockpitActive = true,
                effectiveFontScale = 1.5f,
            ),
        )
        assertTrue(
            shouldUseRowForCameraTrackpadPane(
                maxWidth = 395.dp,
                vehicleCockpitActive = false,
                effectiveFontScale = 1.0f,
            ),
        )
    }

    @Test
    fun merchantReplyTemplateManagerHasZeroViolationsAt15x() {
        assertMerchantReplyTemplateManagerInvariants(fontScale = 1.5f)
    }

    @Test
    fun merchantReplyTemplateManagerHasZeroViolationsAt20x() {
        assertMerchantReplyTemplateManagerInvariants(fontScale = 2.0f)
    }

    @Test
    fun imMerchantContextBarHasZeroViolationsAt15x() {
        assertImMerchantContextBarInvariants(fontScale = 1.5f)
    }

    @Test
    fun imMerchantContextBarHasZeroViolationsAt20x() {
        assertImMerchantContextBarInvariants(fontScale = 2.0f)
    }

    @Test
    fun poserSpatialStepperRowHasZeroViolationsAt15x() {
        assertPoserSpatialStepperInvariants(fontScale = 1.5f)
    }

    @Test
    fun poserSpatialStepperRowHasZeroViolationsAt20x() {
        assertPoserSpatialStepperInvariants(fontScale = 2.0f)
    }

    @Test
    fun cameraTrackpadPaneWithVehicleCockpitStacksUsablyAt320dp() {
        assertCameraTrackpadWithVehicleCockpit(fontScale = 1.0f)
    }

    @Test
    fun cameraTrackpadPaneWithVehicleCockpitStacksUsablyAt20x() {
        assertCameraTrackpadWithVehicleCockpit(fontScale = 2.0f)
    }

    @Test
    fun groupsTitlesSubViewHasZeroViolationsAt15x() {
        assertGroupsTitlesSubViewInvariants(fontScale = 1.5f)
    }

    @Test
    fun groupsTitlesSubViewHasZeroViolationsAt20x() {
        assertGroupsTitlesSubViewInvariants(fontScale = 2.0f)
    }

    @Test
    fun bodyShapeMorphBlenderCardHasZeroViolationsAt15x() {
        assertBodyShapeMorphBlenderInvariants(fontScale = 1.5f)
    }

    @Test
    fun bodyShapeMorphBlenderCardHasZeroViolationsAt20x() {
        assertBodyShapeMorphBlenderInvariants(fontScale = 2.0f)
    }

    @Test
    fun landWatchdogMyLeasesAndMyTenantsHaveZeroViolationsAt20x() {
        val nowMs = 1_700_000_000_000L
        val sampleLease = RentLeaseRecord(
            id = "lease-1",
            rentBoxName = "Harborfront Rent Box",
            parcelName = "Harborfront Boutique Parcel",
            regionName = "Ahern",
            expiryTimeUtcMs = nowMs + 86_400_000L,
            amountLinden = 1200,
        )
        renderAt320dp(fontScale = 2.0f) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                LandWatchdogPanelContent(
                    leases = listOf(sampleLease),
                    nowMs = nowMs,
                    onAddLeaseClick = {},
                    onEditLeaseClick = {},
                    onDeleteLeaseClick = {},
                    onTeleportLeaseClick = {},
                    onExportCalendarClick = {},
                    selectedMode = LandWatchdogMode.MY_LEASES,
                )
            }
        }
        val _ = composeRule.onNodeWithTag("land_watchdog_add_lease_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        assertZeroGuardedViolations(
            surfaceId = "land_watchdog_my_leases",
            surfaceDisplayName = "Land Watchdog My Leases",
            fontScale = 2.0f,
        )
    }

    @Test
    fun landWatchdogMyTenantsHasZeroViolationsAt20x() {
        val nowMs = 1_700_000_000_000L
        val sampleTenant = TenantLeaseRecord(
            id = "tenant-1",
            tenantName = "Alex Resident",
            parcelName = "Harborfront Shop #2",
            regionName = "Ahern",
            rentAmountLinden = 750,
            paidThroughUtcMs = nowMs + 86_400_000L,
        )
        renderAt320dp(fontScale = 2.0f) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                LandWatchdogPanelContent(
                    leases = emptyList(),
                    nowMs = nowMs,
                    onAddLeaseClick = {},
                    onEditLeaseClick = {},
                    onDeleteLeaseClick = {},
                    onTeleportLeaseClick = {},
                    onExportCalendarClick = {},
                    tenantLeases = listOf(sampleTenant),
                    selectedMode = LandWatchdogMode.MY_TENANTS,
                    onAddTenantLeaseClick = {},
                )
            }
        }
        val _ = composeRule.onNodeWithTag("land_watchdog_add_tenant_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        assertZeroGuardedViolations(
            surfaceId = "land_watchdog_my_tenants",
            surfaceDisplayName = "Land Watchdog My Tenants",
            fontScale = 2.0f,
        )
    }

    @Test
    fun lslRevisionHistoryRowsEnforce48dpHeightUnderCompactDensityAt10x() {
        assertLslRevisionHistoryRows48dp(fontScale = 1.0f)
    }

    @Test
    fun lslRevisionHistoryRowsEnforce48dpHeightUnderCompactDensityAt20x() {
        assertLslRevisionHistoryRows48dp(fontScale = 2.0f)
    }

    private fun assertMerchantReplyTemplateManagerInvariants(fontScale: Float) {
        val templates = listOf(
            MerchantReplyTemplate(
                id = "tpl-1",
                label = "Redelivery Sent",
                body = "Hi {buyer}, I just redelivered {item} to your inventory.",
            ),
        )
        renderAt320dp(fontScale) {
            MerchantReplyTemplateManagerSheet(
                templates = templates,
                onSaveTemplate = { _, _, _ -> },
                onDeleteTemplate = {},
                onMoveTemplate = { _, _ -> },
                onDismiss = {},
            )
        }
        val _ = composeRule.onNodeWithTag("im_merchant_template_edit_tpl-1")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        assertZeroGuardedViolations(
            surfaceId = "merchant_reply_template_manager",
            surfaceDisplayName = "Merchant Reply Template Manager",
            fontScale = fontScale,
            useDialogRootIfPresent = true,
        )
    }

    private fun assertImMerchantContextBarInvariants(fontScale: Float) {
        val peerId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val redeliveryFolderId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val purchase = MerchantBuyerPurchase(
            notice = PaymentNotice(
                id = 42L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = peerId,
                targetName = "Buyer Resident",
                isResident = true,
                amount = 499,
                description = "Deluxe Skybox Mesh Pack v3",
                timestampMs = System.currentTimeMillis() - 60_000L,
            ),
            displayDescription = "Deluxe Skybox Mesh Pack v3",
            matchedListing = null,
            redeliveryFolderId = redeliveryFolderId,
        )
        renderAt320dp(fontScale) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                ImMerchantContextBar(
                    peerId = peerId,
                    purchases = listOf(purchase),
                    isConnected = true,
                    onRedeliver = {},
                )
            }
        }
        val _ = composeRule.onNodeWithTag("im_merchant_redeliver_42")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        assertZeroGuardedViolations(
            surfaceId = "im_merchant_context_bar",
            surfaceDisplayName = "IM Merchant Context Bar",
            fontScale = fontScale,
        )
    }

    private fun assertPoserSpatialStepperInvariants(fontScale: Float) {
        renderAt320dp(fontScale) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                PoserSpatialStepperRow(
                    label = "Root Offset Z (Height)",
                    formattedValue = "+0.25m",
                    tagPrefix = "poser_offset_z",
                    onDecrease = {},
                    onIncrease = {},
                )
            }
        }
        val _ = composeRule.onNodeWithTag("poser_offset_z_dec")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("poser_offset_z_inc")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        assertZeroGuardedViolations(
            surfaceId = "poser_spatial_stepper_row",
            surfaceDisplayName = "Poser Spatial Stepper Row",
            fontScale = fontScale,
        )
    }

    private fun assertCameraTrackpadWithVehicleCockpit(fontScale: Float) {
        val cameraRig = CameraRig()
        val driveState = TouchCockpitDriveState(
            isConnected = true,
            isSeated = true,
            scriptControls = ScriptControlState(capturedMask = 0x3FL),
            vehicleCockpitState = VehicleCockpitControlState(preferStandardPad = false),
        )
        renderAt320dp(fontScale) {
            CameraTrackpadPane(
                cameraRig = cameraRig,
                bodyYawRadiansProvider = { 0f },
                showWornHuds = true,
                worldKeyboardFocusActive = false,
                driveState = driveState,
                driveCallbacks = TouchCockpitDriveCallbacks(),
                driveInteractions = TouchCockpitDriveInteractions(),
                modifier = Modifier.fillMaxSize(),
            )
        }
        val trackpadNode = composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface")
        val _ = trackpadNode
            .performScrollTo()
            .assertIsDisplayed()
            .assertWidthIsAtLeast(240.dp)
            .assertHeightIsAtLeast(120.dp)
        val trackpadBounds = trackpadNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected CameraTrackpadPane trackpad width >= 240dp when stacked with VehicleCockpitOverlay, got ${trackpadBounds.right - trackpadBounds.left}",
            (trackpadBounds.right - trackpadBounds.left) >= 240.dp,
        )
        assertZeroGuardedViolations(
            surfaceId = "camera_trackpad_with_vehicle_cockpit",
            surfaceDisplayName = "Camera Trackpad Pane With Vehicle Cockpit",
            fontScale = fontScale,
        )
    }

    private fun assertGroupsTitlesSubViewInvariants(fontScale: Float) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        renderAt320dp(fontScale) {
            GroupsTitlesSubView(
                host = app.host,
                groups = emptyList(),
                activeGroupId = null,
                profiles = emptyMap(),
                titlesMap = emptyMap(),
                currentRegionName = "Ahern Welcome Hub",
                rules = GroupTitleRegionRulesSnapshot(autoSwitchEnabled = true),
                isConnected = true,
                titleUpdateFailedMsg = "Failed to update title",
                runGroupInlineSessionAction = { _, block -> block() },
                onSetAutoSwitchEnabled = {},
                onAssignRegion = { _, _, _ -> },
                onClearRegion = {},
                onToggleDefault = { _, _ -> },
            )
        }
        val autoSwitchNode = composeRule.onNodeWithTag("groups_titles_auto_switch_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val autoSwitchCd = autoSwitchNode.fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.ContentDescription)
            .orEmpty()
            .joinToString(" ")
        assertTrue(
            "Expected non-empty accessible name on groups_titles_auto_switch_toggle, got: '$autoSwitchCd'",
            autoSwitchCd.isNotBlank(),
        )
        assertZeroGuardedViolations(
            surfaceId = "groups_titles_sub_view",
            surfaceDisplayName = "Groups Titles Sub View",
            fontScale = fontScale,
        )
    }

    private fun assertBodyShapeMorphBlenderInvariants(fontScale: Float) {
        val targetParams = VisualParams.defaultParams()
        val editorState = BodyShapeEditorState(
            hydrated = true,
            morphBlend = BodyShapeMorphBlendState(
                active = true,
                targetItemId = UUID.fromString("11111111-1111-1111-1111-111111111111"),
                targetName = "Athletic Tall Shape",
                targetParams = targetParams,
                targetIsMale = false,
                blendFactor = 0.45f,
            ),
        )
        renderAt320dp(fontScale) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                BodyShapeMorphBlenderCard(
                    editorState = editorState,
                    baseShapeName = "Default Base Shape",
                    savedShapeItems = emptyList(),
                    isSyncInProgress = false,
                    onSelectTarget = {},
                    onRetryTarget = {},
                    onBlendFactorChanged = {},
                    onToggleLockGroup = {},
                    onConfirmSexMismatch = {},
                    onCancel = {},
                    onApply = {},
                )
            }
        }
        val sliderNode = composeRule.onNodeWithTag("shape_morph_slider")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val sliderConfig = sliderNode.fetchSemanticsNode().config
        val sliderCd = sliderConfig.getOrNull(SemanticsProperties.ContentDescription)
            .orEmpty()
            .joinToString(" ")
        assertTrue(
            "Expected non-empty accessible name on shape_morph_slider, got: '$sliderCd'",
            sliderCd.isNotBlank(),
        )
        assertTrue(
            "Expected percentage stateDescription on shape_morph_slider",
            sliderConfig.getOrNull(SemanticsProperties.StateDescription) == "45%",
        )
        assertZeroGuardedViolations(
            surfaceId = "body_shape_morph_blender",
            surfaceDisplayName = "Body Shape Morph Blender Card",
            fontScale = fontScale,
        )
    }

    private fun assertLslRevisionHistoryRows48dp(fontScale: Float) {
        val revision = ScriptRevision(
            id = "rev-1",
            scriptKey = "script-key-1",
            timestampMs = 1_700_000_000_000L,
            kind = ScriptRevisionKind.POST_COMPILE,
            compileOutcome = ScriptCompileOutcome.SUCCESS,
            target = "mono",
            source = "default { state_entry() { llSay(0, \"v1\"); } }",
        )
        renderAt320dp(fontScale = fontScale, layoutPack = LayoutPacks.COMPACT) {
            LslScriptRevisionHistoryDialog(
                scriptName = "DoorController.lsl",
                revisions = listOf(revision),
                currentSource = "default { state_entry() { llSay(0, \"v2\"); } }",
                baselineSource = "default { state_entry() { llSay(0, \"live\"); } }",
                readOnly = false,
                onRollback = {},
                onDismiss = {},
            )
        }
        val _ = composeRule.onNodeWithTag("lsl_revision_live_diff_item")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("lsl_revision_item_0")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        assertZeroGuardedViolations(
            surfaceId = "lsl_script_revision_history_compact",
            surfaceDisplayName = "LSL Script Revision History (COMPACT)",
            fontScale = fontScale,
            useDialogRootIfPresent = true,
        )
    }

    private fun renderAt320dp(
        fontScale: Float,
        layoutPack: LayoutPack = LayoutPacks.DEFAULT,
        content: @androidx.compose.runtime.Composable () -> Unit,
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(baseDensity.density, fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = layoutPack,
                ) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        content()
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun assertZeroGuardedViolations(
        surfaceId: String,
        surfaceDisplayName: String,
        fontScale: Float,
        useDialogRootIfPresent: Boolean = false,
    ) {
        val configName = "phone_320dp_font_${fontScale}x"
        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = surfaceId,
            surfaceDisplayName = surfaceDisplayName,
            configName = configName,
            viewportWidthDp = 320f,
            viewportHeightDp = 640f,
            useDialogRootIfPresent = useDialogRootIfPresent,
            fontScale = fontScale,
        ).filter { it.rule in guardedRules }
        assertTrue(
            "Expected zero min_touch_target/collapsed_node/text_mid_word_wrap violations for " +
                "$surfaceId at $configName, got:\n${violations.joinToString("\n") { it.formatMessage() }}",
            violations.isEmpty(),
        )
    }
}
