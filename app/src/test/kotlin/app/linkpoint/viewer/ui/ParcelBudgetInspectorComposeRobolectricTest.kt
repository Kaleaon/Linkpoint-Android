package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.model.CapabilityResourceResult
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.BatchObjectCostProgress
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParcelBudgetMetric
import app.linkpoint.core.scene.ParcelBudgetObjectRow
import app.linkpoint.core.scene.ParcelBudgetSeverity
import app.linkpoint.core.scene.ParcelBudgetSnapshot
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException
import java.nio.file.Files
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ParcelBudgetInspectorComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleSnapshot(): ParcelBudgetSnapshot {
        val rowA = ParcelBudgetObjectRow(
            localId = 101L,
            fullId = UUID.randomUUID(),
            name = "Crystal Fountain",
            ownerId = null,
            ownerName = null,
            worldPos = Vec3(20f, 30f, 25f),
            distanceMeters = 10f,
            primCount = 6,
            landImpact = 48,
            costData = null,
            scriptMemoryBytes = 64L * 1024L,
            scriptMemoryKb = 64L,
            scriptUrls = 1,
            estimatedTextureVramBytes = 4L * 1024L * 1024L,
            uniqueTextureCount = 3,
            residentTextureCount = 3,
            combinedScore = 1.7,
        )
        val rowB = ParcelBudgetObjectRow(
            localId = 202L,
            fullId = UUID.randomUUID(),
            name = "Vendor Server",
            ownerId = null,
            ownerName = null,
            worldPos = Vec3(25f, 30f, 25f),
            distanceMeters = 15f,
            primCount = 2,
            landImpact = 3,
            costData = null,
            scriptMemoryBytes = 768L * 1024L,
            scriptMemoryKb = 768L,
            scriptUrls = 8,
            estimatedTextureVramBytes = 12L * 1024L * 1024L,
            uniqueTextureCount = 4,
            residentTextureCount = 4,
            combinedScore = 4.6,
        )
        return ParcelBudgetSnapshot(
            rows = listOf(rowA, rowB),
            totalLinksetCount = 2,
            costScannedCount = 2,
            totalPrimCount = 8,
            totalLandImpact = 51,
            totalScriptMemoryBytes = 832L * 1024L,
            totalScriptMemoryKb = 832L,
            totalScriptUrls = 9,
            totalEstimatedTextureVramBytes = 16L * 1024L * 1024L,
            uniqueParcelTextureCount = 7,
            residentParcelTextureCount = 7,
        )
    }

    @Test
    fun inspectorShowsResidentVramLabelUnavailableStatesMetricTabsAndRowActions() {
        val snapshot = sampleSnapshot()
        var activeMetric by mutableStateOf(ParcelBudgetMetric.LAND_IMPACT)
        var xrayEnabled by mutableStateOf(false)
        var focusedLocalId: Long? = null
        var beaconLocalId: Long? = null
        var inspectedLocalId: Long? = null
        var returnedLocalId: Long? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("amber")) {
                Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    ParcelBudgetInspectorContent(
                        snapshot = snapshot,
                        parcelName = "Builder Sandbox",
                        parcelMaxPrims = 500,
                        parcelTotalPrims = 51,
                        activeMetric = activeMetric,
                        onSelectMetric = { activeMetric = it },
                        xrayEnabled = xrayEnabled,
                        onToggleXRay = { xrayEnabled = it },
                        isConnected = true,
                        canManage = false,
                        scanProgress = null,
                        getObjectCostAvailable = false,
                        landResourcesAvailable = false,
                        activeBeacon = null,
                        highlightedLocalId = null,
                        onRefresh = {},
                        onFocusObject = { focusedLocalId = it.localId },
                        onToggleBeacon = { beaconLocalId = it.localId },
                        onInspectObject = { inspectedLocalId = it.localId },
                        onRequestReturn = { returnedLocalId = it.localId },
                    )
                }
            }
        }

        // Explicit Resident GPU est. disclaimer & unavailable capability notices
        composeRule.onNodeWithTag("parcel_budget_vram_disclaimer").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_budget_cap_cost_unavailable").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_budget_cap_land_resources_unavailable").performScrollTo().assertIsDisplayed()

        // Ranked rows still render with color+text severity labels
        composeRule.onNodeWithTag("parcel_budget_row_101").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_budget_row_202").performScrollTo().assertIsDisplayed()

        // Return button disabled when !canManage
        composeRule.onNodeWithTag("parcel_budget_return_101").performScrollTo().assertIsNotEnabled()

        // Metric tab switching updates active metric without crashing
        composeRule.onNodeWithTag("parcel_budget_tab_script_kb").performScrollTo().performClick()
        assertEquals(ParcelBudgetMetric.SCRIPT_KB, activeMetric)

        // X-Ray toggle and object actions invoke callbacks
        composeRule.onNodeWithTag("parcel_budget_xray_toggle").performScrollTo().performClick()
        assertTrue(xrayEnabled)

        composeRule.onNodeWithTag("parcel_budget_focus_101").performScrollTo().performClick()
        assertEquals(101L, focusedLocalId)

        composeRule.onNodeWithTag("parcel_budget_beacon_101").performScrollTo().performClick()
        assertEquals(101L, beaconLocalId)

        composeRule.onNodeWithTag("parcel_budget_inspect_202").performScrollTo().performClick()
        assertEquals(202L, inspectedLocalId)

        assertEquals(null, returnedLocalId)
    }

    @Test
    fun inspectorEnablesReturnButtonWhenUserCanManageParcel() {
        val snapshot = sampleSnapshot()
        var returnRequested: Long? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("amber")) {
                Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    ParcelBudgetInspectorContent(
                        snapshot = snapshot,
                        parcelName = "Builder Sandbox",
                        parcelMaxPrims = 500,
                        parcelTotalPrims = 51,
                        activeMetric = ParcelBudgetMetric.LAND_IMPACT,
                        onSelectMetric = {},
                        xrayEnabled = false,
                        onToggleXRay = {},
                        isConnected = true,
                        canManage = true,
                        scanProgress = null,
                        getObjectCostAvailable = true,
                        landResourcesAvailable = true,
                        activeBeacon = null,
                        highlightedLocalId = 101L,
                        onRefresh = {},
                        onFocusObject = null,
                        onToggleBeacon = {},
                        onInspectObject = null,
                        onRequestReturn = { returnRequested = it.localId },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("parcel_budget_return_101").performScrollTo().assertIsEnabled().performClick()
        assertEquals(101L, returnRequested)
    }

    @Test
    fun projectedWorldLabelOverlayRendersInteractiveObjectBudgetBadgeAndDispatchesTap() {
        val objId = UUID.randomUUID()
        val label = ProjectedWorldLabel(
            localId = 555L,
            kind = ProjectedWorldLabelKind.OBJECT_BUDGET,
            text = "Crystal Fountain",
            secondaryText = "48 LI",
            textColorArgb = ParcelBudgetSeverity.HIGH.badgeArgb,
            screenX = 200f,
            screenY = 200f,
            distanceMeters = 12f,
            objectFullId = objId,
            budgetSeverity = ParcelBudgetSeverity.HIGH,
            budgetMetric = ParcelBudgetMetric.LAND_IMPACT,
            budgetMetricLabel = "48 LI",
        )
        val flow = MutableStateFlow(listOf(label))
        var tappedLabel: ProjectedWorldLabel? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("amber")) {
                ProjectedWorldLabelOverlay(
                    labelsFlow = flow,
                    visible = true,
                    allowAvatarNames = true,
                    objectBudgetXRayEnabled = true,
                    onSelectBudgetObject = { tappedLabel = it },
                )
            }
        }

        composeRule.onNodeWithTag("world_budget_badge_555").assertIsDisplayed().performClick()
        assertEquals(555L, tappedLabel?.localId)
        assertEquals(objId, tappedLabel?.objectFullId)
    }

    @Test
    fun worldObjectBudgetXRayHudChipCyclesMetricAndDisables() {
        var metric by mutableStateOf(ParcelBudgetMetric.LAND_IMPACT)
        var disabled = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("amber")) {
                WorldObjectBudgetXRayHudChip(
                    metric = metric,
                    minHeight = HUD_MIN_TOUCH_TARGET,
                    onCycleMetric = { metric = ParcelBudgetMetric.SCRIPT_KB },
                    onDisable = { disabled = true },
                )
            }
        }

        composeRule.onNodeWithTag("world_object_budget_xray_chip").assertIsDisplayed().performClick()
        assertEquals(ParcelBudgetMetric.SCRIPT_KB, metric)

        composeRule.onNodeWithTag("world_object_budget_xray_off_button").assertIsDisplayed().performClick()
        assertTrue(disabled)
    }

    @Test
    fun worldObjectBudgetXRayHudChipEmitsSelectionTickOnCycleAndButtonTapOnDisable() {
        var metric by mutableStateOf(ParcelBudgetMetric.LAND_IMPACT)
        var disabled = false
        val capturedSounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("amber")) {
                CompositionLocalProvider(
                    LocalUiAudioFeedback provides { sound -> capturedSounds += sound },
                ) {
                    WorldObjectBudgetXRayHudChip(
                        metric = metric,
                        minHeight = HUD_MIN_TOUCH_TARGET,
                        onCycleMetric = { metric = ParcelBudgetMetric.SCRIPT_KB },
                        onDisable = { disabled = true },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        capturedSounds.clear()

        composeRule.onNodeWithTag("world_object_budget_xray_chip").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(ParcelBudgetMetric.SCRIPT_KB, metric)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), capturedSounds)

        capturedSounds.clear()
        composeRule.onNodeWithTag("world_object_budget_xray_off_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(disabled)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), capturedSounds)
    }

    @Test
    fun inspectorStacksXRayAndRefreshFullWidthAtLargeFontScale() {
        val snapshot = sampleSnapshot()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.byKey("amber")) {
                    Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        ParcelBudgetInspectorContent(
                            snapshot = snapshot,
                            parcelName = "Builder Sandbox",
                            parcelMaxPrims = 500,
                            parcelTotalPrims = 51,
                            activeMetric = ParcelBudgetMetric.LAND_IMPACT,
                            onSelectMetric = {},
                            xrayEnabled = false,
                            onToggleXRay = {},
                            isConnected = true,
                            canManage = true,
                            scanProgress = null,
                            getObjectCostAvailable = true,
                            landResourcesAvailable = true,
                            activeBeacon = null,
                            highlightedLocalId = null,
                            onRefresh = {},
                            onFocusObject = null,
                            onToggleBeacon = {},
                            onInspectObject = null,
                            onRequestReturn = {},
                        )
                    }
                }
            }
        }

        val xrayBounds = composeRule.onNodeWithTag("parcel_budget_xray_toggle")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val refreshBounds = composeRule.onNodeWithTag("parcel_budget_refresh_button")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Refresh button (${refreshBounds.top}) to stack below X-Ray button (${xrayBounds.bottom})",
            refreshBounds.top >= xrayBounds.bottom,
        )
        val widthDelta = if (xrayBounds.right >= refreshBounds.right) {
            xrayBounds.right - refreshBounds.right
        } else {
            refreshBounds.right - xrayBounds.right
        }
        assertTrue(
            "Expected X-Ray and Refresh buttons to share full width (widthDelta=$widthDelta)",
            widthDelta <= 2.dp,
        )
    }

    @Test
    @Config(qualifiers = "+de")
    fun germanLocaleRendersLocalizedSeverityLabelsUnitsDecimalCommaAndUnnamedObjectFallback() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val unnamedRow = ParcelBudgetObjectRow(
            localId = 303L,
            fullId = UUID.randomUUID(),
            name = "",
            ownerId = null,
            ownerName = null,
            worldPos = Vec3(12f, 0f, 1.5f),
            distanceMeters = 12f,
            primCount = 4,
            landImpact = 48,
            costData = null,
            scriptMemoryBytes = 128L * 1024L,
            scriptMemoryKb = 128L,
            scriptUrls = 2,
            estimatedTextureVramBytes = (1.5 * 1024.0 * 1024.0).toLong(),
            uniqueTextureCount = 2,
            residentTextureCount = 2,
            combinedScore = 1.7,
        )
        val snapshot = ParcelBudgetSnapshot(
            rows = listOf(unnamedRow),
            totalLinksetCount = 1,
            costScannedCount = 1,
            totalPrimCount = 4,
            totalLandImpact = 48,
            totalScriptMemoryBytes = 128L * 1024L,
            totalScriptMemoryKb = 128L,
            totalScriptUrls = 2,
            totalEstimatedTextureVramBytes = (1.5 * 1024.0 * 1024.0).toLong(),
            uniqueParcelTextureCount = 2,
            residentParcelTextureCount = 2,
        )

        val prevLocale = Locale.getDefault()
        Locale.setDefault(Locale.GERMANY)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("amber")) {
                    Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        ParcelBudgetInspectorContent(
                            snapshot = snapshot,
                            parcelName = "Sandkasten",
                            parcelMaxPrims = 500,
                            parcelTotalPrims = 48,
                            activeMetric = ParcelBudgetMetric.COMBINED,
                            onSelectMetric = {},
                            xrayEnabled = false,
                            onToggleXRay = {},
                            isConnected = true,
                            canManage = false,
                            scanProgress = null,
                            getObjectCostAvailable = true,
                            landResourcesAvailable = true,
                            activeBeacon = null,
                            highlightedLocalId = null,
                            onRefresh = {},
                            onFocusObject = null,
                            onToggleBeacon = {},
                            onInspectObject = null,
                            onRequestReturn = {},
                        )
                    }
                }
            }

            // Blank row name resolves to German world_parcel_budget_unnamed_object
            composeRule.onNodeWithText(context.getString(R.string.world_parcel_budget_unnamed_object))
                .performScrollTo()
                .assertIsDisplayed()
            // Combined score uses German decimal comma and localized High severity label ("Hoch")
            composeRule.onNodeWithText("1,7× · Hoch")
                .performScrollTo()
                .assertIsDisplayed()
            // Summary and row VRAM use German decimal comma ("1,5 MB")
            composeRule.onNodeWithText(context.getString(R.string.world_parcel_budget_summary_vram, "1,5 MB"))
                .performScrollTo()
                .assertIsDisplayed()
            composeRule.onNodeWithText(context.getString(R.string.world_parcel_budget_row_vram, "1,5 MB"))
                .performScrollTo()
                .assertIsDisplayed()

            // 3D badge builder + projector keep metricValueText separate from severity (no double severity)
            val badges = buildObjectBudgetBadges(
                snapshot = snapshot,
                metric = ParcelBudgetMetric.COMBINED,
                context = context,
                locale = Locale.GERMANY,
            )
            val badge = badges.getValue(303L)
            assertEquals("1,7×", badge.metricValueText)
            assertEquals("", badge.objectName)

            val scene = SceneStore()
            scene.putForTest(
                SimObject(
                    localId = 303L,
                    fullId = unnamedRow.fullId,
                    pcode = PCode.PRIM,
                    position = Vec3(12f, 0f, 1.5f),
                ),
            )
            val projected = WorldLabelProjector.projectLabels(
                scene = scene,
                selfAvatarId = null,
                knownNameProvider = { null },
                pose = CameraPose(
                    eye = Vec3(0f, 0f, 1.5f),
                    center = Vec3(20f, 0f, 1.5f),
                    up = Vec3(0f, 0f, 1f),
                ),
                fovDegrees = 60f,
                nearPlane = 0.1f,
                farPlane = 256f,
                selfLocalId = null,
                width = 1280,
                height = 720,
                showHoverText = false,
                showAvatarNameplates = false,
                allowAvatarNames = false,
                showObjectBudgetXRay = true,
                objectBudgetBadges = badges,
            )
            assertEquals(1, projected.size)
            val projectedLabel = projected.single()
            assertEquals("1,7×", projectedLabel.budgetMetricLabel)
            assertFalse(
                "Projected budgetMetricLabel must not embed severity shortLabel",
                projectedLabel.budgetMetricLabel.orEmpty().contains("High"),
            )
        } finally {
            Locale.setDefault(prevLocale)
        }
    }

    @Test
    @Config(qualifiers = "+de")
    fun projectedWorldLabelOverlayLocalizesUnnamedObjectAndSeverityInContentDescription() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val label = ProjectedWorldLabel(
            localId = 606L,
            kind = ProjectedWorldLabelKind.OBJECT_BUDGET,
            text = "",
            secondaryText = "1,5 MB",
            textColorArgb = ParcelBudgetSeverity.HIGH.badgeArgb,
            screenX = 200f,
            screenY = 200f,
            distanceMeters = 10f,
            objectFullId = UUID.randomUUID(),
            budgetSeverity = ParcelBudgetSeverity.HIGH,
            budgetMetric = ParcelBudgetMetric.TEXTURE_VRAM,
            budgetMetricLabel = "1,5 MB",
        )
        val flow = MutableStateFlow(listOf(label))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("amber")) {
                ProjectedWorldLabelOverlay(
                    labelsFlow = flow,
                    visible = true,
                    allowAvatarNames = true,
                    objectBudgetXRayEnabled = true,
                    onSelectBudgetObject = {},
                )
            }
        }

        val expectedCd = context.getString(
            R.string.world_parcel_budget_badge_cd,
            context.getString(R.string.world_parcel_budget_unnamed_object),
            "1,5 MB",
            context.getString(R.string.world_parcel_budget_severity_high),
        )
        composeRule.onNodeWithTag("world_budget_badge_606")
            .assertIsDisplayed()
            .assertContentDescriptionEquals(expectedCd)
    }

    @Test
    fun costScanExceptionClearsProgressHidesBarAndShowsRetryableErrorBanner() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val snapshot = sampleSnapshot()
        var scanProgress by mutableStateOf<BatchObjectCostProgress?>(null)
        var costScanFeedback by mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle)
        var scanGeneration = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("amber")) {
                Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    ParcelBudgetInspectorContent(
                        snapshot = snapshot,
                        parcelName = "Builder Sandbox",
                        parcelMaxPrims = 500,
                        parcelTotalPrims = 51,
                        activeMetric = ParcelBudgetMetric.LAND_IMPACT,
                        onSelectMetric = {},
                        xrayEnabled = false,
                        onToggleXRay = {},
                        isConnected = true,
                        canManage = true,
                        scanProgress = scanProgress,
                        getObjectCostAvailable = true,
                        landResourcesAvailable = true,
                        activeBeacon = null,
                        highlightedLocalId = null,
                        onRefresh = { scanGeneration += 1 },
                        onFocusObject = null,
                        onToggleBeacon = {},
                        onInspectObject = null,
                        onRequestReturn = {},
                        costScanFeedback = costScanFeedback,
                        onRetryCostScan = {
                            costScanFeedback = AsyncActionFeedback.Idle
                            scanGeneration += 1
                        },
                        onDismissCostScan = { costScanFeedback = AsyncActionFeedback.Idle },
                    )
                }
            }
        }

        val rawSensitiveDetail = "https://sim.example.com/cap/12345678-1234-1234-1234-1234567890ab HTTP 500"
        costScanFeedback = runParcelBudgetCostScan(
            context = context,
            requestCosts = { onProgress ->
                onProgress(BatchObjectCostProgress(completedCount = 1, totalCount = 4, cachedCount = 0, fetchedCount = 1))
                throw RuntimeException(rawSensitiveDetail)
            },
            onProgress = { scanProgress = it },
            onCompleted = {},
            onClearProgress = { scanProgress = null },
        )

        assertNull("scanProgress must be cleared in finally after mid-scan exception", scanProgress)
        val errorFeedback = costScanFeedback as AsyncActionFeedback.Error
        assertFalse(
            "Error banner must not leak raw capability URL or UUID",
            errorFeedback.message.contains("sim.example.com") || errorFeedback.message.contains("12345678"),
        )

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_budget_scan_progress").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_budget_cost_scan_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_budget_row_101").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_budget_vram_disclaimer").performScrollTo().assertIsDisplayed()

        // Tapping Retry increments scanGeneration and clears the error banner.
        composeRule.onNode(
            hasText(context.getString(UiComponentsR.string.action_retry)) and
                hasAnyAncestor(hasTestTag("parcel_budget_cost_scan_banner")),
        ).performScrollTo().performClick()
        assertEquals(1, scanGeneration)
        assertEquals(AsyncActionFeedback.Idle, costScanFeedback)
        composeRule.onNodeWithTag("parcel_budget_cost_scan_banner").assertDoesNotExist()
    }

    @Test
    fun capabilityResourceErrorsRenderLocalizedRetryableAndDismissibleBanners() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val snapshot = sampleSnapshot()
        var costScanFeedback by mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle)
        var landResourcesFeedback by mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle)
        var scanGeneration = 0

        costScanFeedback = runParcelBudgetCostScan(
            context = context,
            requestCosts = { CapabilityResourceResult.Error("Batch object cost request failed") },
            onProgress = {},
            onCompleted = {},
            onClearProgress = {},
        )
        landResourcesFeedback = runParcelBudgetLandResourcesFetch(
            context = context,
            requestLandResources = { CapabilityResourceResult.Error("Parcel ID unavailable") },
            onAvailable = {},
        )

        assertTrue(costScanFeedback is AsyncActionFeedback.Error)
        assertTrue(landResourcesFeedback is AsyncActionFeedback.Error)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("amber")) {
                Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    ParcelBudgetInspectorContent(
                        snapshot = snapshot,
                        parcelName = "Builder Sandbox",
                        parcelMaxPrims = 500,
                        parcelTotalPrims = 51,
                        activeMetric = ParcelBudgetMetric.LAND_IMPACT,
                        onSelectMetric = {},
                        xrayEnabled = false,
                        onToggleXRay = {},
                        isConnected = true,
                        canManage = true,
                        scanProgress = null,
                        getObjectCostAvailable = true,
                        landResourcesAvailable = true,
                        activeBeacon = null,
                        highlightedLocalId = null,
                        onRefresh = { scanGeneration += 1 },
                        onFocusObject = null,
                        onToggleBeacon = {},
                        onInspectObject = null,
                        onRequestReturn = {},
                        costScanFeedback = costScanFeedback,
                        onRetryCostScan = {
                            costScanFeedback = AsyncActionFeedback.Idle
                            scanGeneration += 1
                        },
                        onDismissCostScan = { costScanFeedback = AsyncActionFeedback.Idle },
                        landResourcesFeedback = landResourcesFeedback,
                        onRetryLandResources = {
                            landResourcesFeedback = AsyncActionFeedback.Idle
                            scanGeneration += 1
                        },
                        onDismissLandResources = { landResourcesFeedback = AsyncActionFeedback.Idle },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("parcel_budget_cost_scan_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_budget_land_resources_banner").performScrollTo().assertIsDisplayed()

        // Retry on LandResources banner increments scanGeneration and clears the banner.
        composeRule.onNode(
            hasText(context.getString(UiComponentsR.string.action_retry)) and
                hasAnyAncestor(hasTestTag("parcel_budget_land_resources_banner")),
        ).performScrollTo().performClick()
        assertEquals(1, scanGeneration)
        assertEquals(AsyncActionFeedback.Idle, landResourcesFeedback)
        composeRule.onNodeWithTag("parcel_budget_land_resources_banner").assertDoesNotExist()

        // Dismiss on cost scan banner clears it without incrementing scanGeneration.
        composeRule.onNode(
            hasText(context.getString(FeatureInventoryR.string.social_info_dismiss)) and
                hasAnyAncestor(hasTestTag("parcel_budget_cost_scan_banner")),
        ).performScrollTo().performClick()
        assertEquals(1, scanGeneration)
        assertEquals(AsyncActionFeedback.Idle, costScanFeedback)
        composeRule.onNodeWithTag("parcel_budget_cost_scan_banner").assertDoesNotExist()
    }

    @Test
    fun costScanAndLandResourcesRethrowCancellationAndClearProgress() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        var cleared = false
        var costCancelled = false
        try {
            val _ = runParcelBudgetCostScan(
                context = context,
                requestCosts = { onProgress ->
                    onProgress(BatchObjectCostProgress(completedCount = 1, totalCount = 3, cachedCount = 0, fetchedCount = 1))
                    throw CancellationException("cancelled")
                },
                onProgress = {},
                onCompleted = {},
                onClearProgress = { cleared = true },
            )
        } catch (_: CancellationException) {
            costCancelled = true
        }
        assertTrue("Cost scan must rethrow CancellationException", costCancelled)
        assertTrue("Cost scan finally must clear scanProgress on cancellation", cleared)

        var landCancelled = false
        try {
            val _ = runParcelBudgetLandResourcesFetch(
                context = context,
                requestLandResources = { throw CancellationException("cancelled") },
                onAvailable = {},
            )
        } catch (_: CancellationException) {
            landCancelled = true
        }
        assertTrue("LandResources fetch must rethrow CancellationException", landCancelled)
    }

    @Test
    fun returnObjectFeedbackCoversSuccessDisconnectedUnauthorizedAndThrownFailure() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val snapshot = sampleSnapshot()
        var returnFeedback by mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("amber")) {
                Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    ParcelBudgetInspectorContent(
                        snapshot = snapshot,
                        parcelName = "Builder Sandbox",
                        parcelMaxPrims = 500,
                        parcelTotalPrims = 51,
                        activeMetric = ParcelBudgetMetric.LAND_IMPACT,
                        onSelectMetric = {},
                        xrayEnabled = false,
                        onToggleXRay = {},
                        isConnected = true,
                        canManage = true,
                        scanProgress = null,
                        getObjectCostAvailable = true,
                        landResourcesAvailable = true,
                        activeBeacon = null,
                        highlightedLocalId = null,
                        onRefresh = {},
                        onFocusObject = null,
                        onToggleBeacon = {},
                        onInspectObject = null,
                        onRequestReturn = {},
                        returnFeedback = returnFeedback,
                        onDismissReturnFeedback = { returnFeedback = AsyncActionFeedback.Idle },
                    )
                }
            }
        }

        val dir = Files.createTempDirectory("linkpoint-parcel-budget-return-test").toFile()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        // Executor-backed dispatcher, not a real dispatcher (guardrail).
        val ioExecutor = Executors.newFixedThreadPool(4) { runnable ->
            Thread(runnable, "test-parcel-session-io").apply { isDaemon = true }
        }
        val scope = CoroutineScope(SupervisorJob() + ioExecutor.asCoroutineDispatcher())
        try {
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )

            // 1. Disconnected session produces localized error banner.
            val disconnectedFeedback = executeParcelBudgetObjectReturn(
                context = context,
                session = session,
                canManage = true,
                objectLabel = "Crystal Fountain",
            ) {}
            assertEquals(
                AsyncActionFeedback.Error(context.getString(UiComponentsR.string.shell_reconnecting_action_unavailable)),
                disconnectedFeedback,
            )

            LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).use { server ->
                server.start()
                val grid = Grid("local", "Linkpoint Local", server.endpoint.loginUrl)
                val login = LoginClient.login(http, LoginRequest(grid, "Budget Tester", "local", deviceId = "dev-budget"))
                session.connect(login)

                // 2. Unauthorized user produces localized error banner.
                val unauthorizedFeedback = executeParcelBudgetObjectReturn(
                    context = context,
                    session = session,
                    canManage = false,
                    objectLabel = "Crystal Fountain",
                ) {}
                assertEquals(
                    AsyncActionFeedback.Error(context.getString(R.string.world_parcel_budget_return_unauthorized)),
                    unauthorizedFeedback,
                )

                // 3. Connected & authorized dispatch produces dismissible success banner.
                var dispatchedCount = 0
                val successFeedback = executeParcelBudgetObjectReturn(
                    context = context,
                    session = session,
                    canManage = true,
                    objectLabel = "Crystal Fountain",
                ) {
                    dispatchedCount += 1
                }
                assertEquals(1, dispatchedCount)
                assertEquals(
                    AsyncActionFeedback.Success(
                        context.getString(R.string.world_parcel_budget_return_sent, "Crystal Fountain"),
                    ),
                    successFeedback,
                )

                returnFeedback = successFeedback
                composeRule.waitForIdle()
                composeRule.onNodeWithTag("parcel_budget_return_feedback_banner").performScrollTo().assertIsDisplayed()
                composeRule.onNodeWithText(
                    context.getString(R.string.world_parcel_budget_return_sent, "Crystal Fountain"),
                ).performScrollTo().assertIsDisplayed()
                composeRule.onNode(
                    hasText(context.getString(FeatureInventoryR.string.social_info_dismiss)) and
                        hasAnyAncestor(hasTestTag("parcel_budget_return_feedback_banner")),
                ).performScrollTo().performClick()
                assertEquals(AsyncActionFeedback.Idle, returnFeedback)
                composeRule.onNodeWithTag("parcel_budget_return_feedback_banner").assertDoesNotExist()

                // 4. Thrown IOException produces sanitized dismissible error banner.
                val thrownFeedback = executeParcelBudgetObjectReturn(
                    context = context,
                    session = session,
                    canManage = true,
                    objectLabel = "Crystal Fountain",
                ) {
                    throw IOException("raw circuit failure 9999-aaaa")
                }
                val thrownError = thrownFeedback as AsyncActionFeedback.Error
                assertFalse(
                    "Return error banner must not expose raw exception text",
                    thrownError.message.contains("raw circuit failure"),
                )

                returnFeedback = thrownError
                composeRule.waitForIdle()
                composeRule.onNodeWithTag("parcel_budget_return_feedback_banner").performScrollTo().assertIsDisplayed()
                composeRule.onNode(
                    hasText(context.getString(FeatureInventoryR.string.social_info_dismiss)) and
                        hasAnyAncestor(hasTestTag("parcel_budget_return_feedback_banner")),
                ).performScrollTo().performClick()
                assertEquals(AsyncActionFeedback.Idle, returnFeedback)

                // 5. Mid-call disconnect IllegalStateException produces disconnected error banner.
                val raceFeedback = executeParcelBudgetObjectReturn(
                    context = context,
                    session = session,
                    canManage = true,
                    objectLabel = "Crystal Fountain",
                ) {
                    throw IllegalStateException("Not connected")
                }
                assertEquals(
                    AsyncActionFeedback.Error(context.getString(UiComponentsR.string.shell_reconnecting_action_unavailable)),
                    raceFeedback,
                )

                session.logout()
            }
        } finally {
            scope.cancel()
            ioExecutor.shutdownNow()
            dir.deleteRecursively()
        }
    }

    @Test
    fun inspectorSheetSeverityBadgesMeetContrastFloorsAcrossAll64PalettesAndPacks() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            Triple("default", LayoutPacks.DEFAULT, false),
            Triple("oled_void", LayoutPacks.LCARS, false),
            Triple("brutalist", LayoutPacks.BRUTALIST, false),
            Triple("high_contrast", LayoutPacks.DEFAULT, true),
        )
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, pack, highContrast) in modes) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                val cardSurfaces = listOf(
                    "regular" to cs.surfaceContainerLow,
                    "highlighted" to cs.subtleContainerTint(ContainerTone.PRIMARY, highContrast = highContrast),
                )
                for ((surfaceName, cardSurface) in cardSurfaces) {
                    val opaqueCard = ColorContrast.compositeOver(cardSurface, cs.surface)
                    for (severity in ParcelBudgetSeverity.entries) {
                        val badgeColors = resolveParcelBudgetCardBadgeColors(
                            severity = severity,
                            colorScheme = cs,
                            lpColors = extra,
                            cardSurface = cardSurface,
                            look = look,
                        )
                        val effectiveBadgeBg = ColorContrast.compositeOver(badgeColors.containerColor, opaqueCard)
                        val tag = "${palette.key}/$modeName/$surfaceName/$severity"
                        val textRatio = ColorContrast.contrastRatio(badgeColors.textColor, effectiveBadgeBg)
                        if (textRatio + epsilon < look.textFloor) {
                            failures += "$tag: text contrast $textRatio < ${look.textFloor}"
                        }
                        val borderOnCard = ColorContrast.contrastRatio(badgeColors.borderColor, opaqueCard)
                        if (borderOnCard + epsilon < look.chromeFloor) {
                            failures += "$tag: border vs card contrast $borderOnCard < ${look.chromeFloor}"
                        }
                        val borderOnBadge = ColorContrast.contrastRatio(badgeColors.borderColor, effectiveBadgeBg)
                        if (borderOnBadge + epsilon < look.chromeFloor) {
                            failures += "$tag: border vs badge contrast $borderOnBadge < ${look.chromeFloor}"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Inspector sheet severity badge contrast failures (${failures.size}):\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun inspectorSheetRendersSeverityBadgesAcrossOledVoidBrutalistAndHighContrastThemes() {
        val snapshot = sampleSnapshot()
        var activePack by mutableStateOf(LayoutPacks.LCARS)
        var activeHighContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("amber"),
                layout = activePack,
                highContrastOverride = activeHighContrast,
            ) {
                Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    ParcelBudgetInspectorContent(
                        snapshot = snapshot,
                        parcelName = "Builder Sandbox",
                        parcelMaxPrims = 500,
                        parcelTotalPrims = 51,
                        activeMetric = ParcelBudgetMetric.LAND_IMPACT,
                        onSelectMetric = {},
                        xrayEnabled = false,
                        onToggleXRay = {},
                        isConnected = true,
                        canManage = false,
                        scanProgress = null,
                        getObjectCostAvailable = true,
                        landResourcesAvailable = true,
                        activeBeacon = null,
                        highlightedLocalId = 101L,
                        onRefresh = {},
                        onFocusObject = null,
                        onToggleBeacon = {},
                        onInspectObject = null,
                        onRequestReturn = {},
                    )
                }
            }
        }

        // OLED Void (LCARS)
        composeRule.onNodeWithTag("parcel_budget_severity_101").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_budget_severity_202").performScrollTo().assertIsDisplayed()

        // Brutalist
        activePack = LayoutPacks.BRUTALIST
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_budget_severity_101").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_budget_severity_202").performScrollTo().assertIsDisplayed()

        // High Contrast
        activePack = LayoutPacks.DEFAULT
        activeHighContrast = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_budget_severity_101").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_budget_severity_202").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun inspectorContentVirtualizesLargeRowListInBoundedPinnedChromeAndRespectsUnifiedScroll() {
        val rows = (1..40).map { idx ->
            ParcelBudgetObjectRow(
                localId = 1_000L + idx,
                fullId = UUID.randomUUID(),
                name = "Parcel Prop $idx",
                ownerId = null,
                ownerName = null,
                worldPos = Vec3(10f + idx, 20f, 25f),
                distanceMeters = idx.toFloat(),
                primCount = idx,
                landImpact = 50 - idx,
                costData = null,
                scriptMemoryBytes = idx * 16L * 1024L,
                scriptMemoryKb = idx * 16L,
                scriptUrls = 1,
                estimatedTextureVramBytes = idx * 512L * 1024L,
                uniqueTextureCount = 1,
                residentTextureCount = 1,
                combinedScore = idx.toDouble(),
            )
        }
        val largeSnapshot = ParcelBudgetSnapshot(
            rows = rows,
            totalLinksetCount = rows.size,
            costScannedCount = rows.size,
            totalPrimCount = rows.sumOf { it.primCount },
            totalLandImpact = rows.sumOf { it.landImpact ?: 0 },
            totalScriptMemoryBytes = rows.sumOf { it.scriptMemoryBytes ?: 0L },
            totalScriptMemoryKb = rows.sumOf { it.scriptMemoryKb ?: 0L },
            totalScriptUrls = rows.sumOf { it.scriptUrls ?: 0 },
            totalEstimatedTextureVramBytes = rows.sumOf { it.estimatedTextureVramBytes },
            uniqueParcelTextureCount = rows.size,
            residentParcelTextureCount = rows.size,
        )
        var unifiedScroll by mutableStateOf(false)
        var focusedLocalId: Long? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("amber")) {
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides unifiedScroll) {
                    val containerModifier = if (unifiedScroll) {
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    } else {
                        Modifier.fillMaxSize()
                    }
                    Box(modifier = containerModifier) {
                        ParcelBudgetInspectorContent(
                            snapshot = largeSnapshot,
                            parcelName = "Dense Gallery",
                            parcelMaxPrims = 1500,
                            parcelTotalPrims = 820,
                            activeMetric = ParcelBudgetMetric.LAND_IMPACT,
                            onSelectMetric = {},
                            xrayEnabled = false,
                            onToggleXRay = {},
                            isConnected = true,
                            canManage = false,
                            scanProgress = null,
                            getObjectCostAvailable = true,
                            landResourcesAvailable = true,
                            activeBeacon = null,
                            highlightedLocalId = null,
                            onRefresh = {},
                            onFocusObject = { focusedLocalId = it.localId },
                            onToggleBeacon = {},
                            onInspectObject = null,
                            onRequestReturn = {},
                        )
                    }
                }
            }
        }

        // Pinned chrome (unifiedScroll == false) uses LazyColumn: far-down row is virtualized until scrolled to.
        composeRule.onNodeWithTag("parcel_budget_row_1040").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_budget_inspector_content")
            .performScrollToNode(hasTestTag("parcel_budget_row_1040"))
        composeRule.onNodeWithTag("parcel_budget_row_1040").assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_budget_focus_1040").performClick()
        assertEquals(1_040L, focusedLocalId)

        // Switching to compact unified scroll renders keyed Column inside ancestor verticalScroll without crashing.
        unifiedScroll = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_budget_row_1001").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_budget_row_1040").performScrollTo().assertIsDisplayed()
    }
}
