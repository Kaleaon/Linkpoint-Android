package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParcelBudgetMetric
import app.linkpoint.core.scene.ParcelBudgetObjectRow
import app.linkpoint.core.scene.ParcelBudgetSeverity
import app.linkpoint.core.scene.ParcelBudgetSnapshot
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ParcelBudgetInspectorComposeRobolectricTest {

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
    fun xrayAndRefreshButtonsStackAtFullWidthAtLargeFontScale() {
        val snapshot = sampleSnapshot()
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.byKey("amber")) {
                    Box(
                        modifier = Modifier
                            .width(320.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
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

        val xrayNode = composeRule.onNodeWithTag("parcel_budget_xray_toggle")
        val refreshNode = composeRule.onNodeWithTag("parcel_budget_refresh_button")
        val _ = xrayNode.performScrollTo().assertHeightIsAtLeast(48.dp)
        val _ = refreshNode.performScrollTo().assertHeightIsAtLeast(48.dp)
        val xrayBounds = xrayNode.getUnclippedBoundsInRoot()
        val refreshBounds = refreshNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Refresh button (${refreshBounds.top}) to stack below X-Ray button (${xrayBounds.bottom})",
            refreshBounds.top >= xrayBounds.bottom,
        )
        assertTrue(
            "Expected stacked X-Ray (${xrayBounds.right - xrayBounds.left}) and Refresh (${refreshBounds.right - refreshBounds.left}) buttons to match full width",
            (xrayBounds.right - xrayBounds.left) >= 280.dp && (refreshBounds.right - refreshBounds.left) >= 280.dp,
        )
    }
}
