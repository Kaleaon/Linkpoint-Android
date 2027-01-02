package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.RegionRestartState
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedDropdownSelectorBorder
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceRuleStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RegionRestartEvacuationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleRestartRecord(id: String = "alert:restart:1"): NotificationRecord = NotificationRecord(
        id = id,
        category = NotificationCategory.ALERTS,
        kind = NotificationKind.SIMULATOR_ALERT,
        title = "Simulator Alert",
        body = "This region will restart for rolling maintenance. Teleport to a safe region before the timer reaches zero.",
        timestampMs = 1_000_000L,
        status = NotificationStatus.UNREAD,
        sessionBound = true,
    )

    @Test
    fun restartSheetTicksCountdownSelectsLandmarkAndInvokesTeleportToLandmark() {
        val nowMs = AtomicLong(1_000_000L)
        val bayCityAssetId = UUID.randomUUID()
        val ahernAssetId = UUID.randomUUID()
        val favItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Bay City Harbor",
            description = "",
            assetId = bayCityAssetId,
            invType = 3,
            assetType = 3,
        )
        val otherItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Ahern Courtyard",
            description = "",
            assetId = ahernAssetId,
            invType = 3,
            assetType = 3,
        )
        val landmarks = buildRestartLandmarkOptions(
            favorites = listOf(favItem),
            allLandmarks = listOf(favItem, otherItem),
            inventory = InventoryState(),
            fallbackName = "Landmark",
        )
        assertEquals(2, landmarks.size)
        assertTrue(landmarks[0].isFavorite)

        val restartState = RegionRestartState(
            regionName = "Caledon Oxbridge",
            restartAtMs = 1_000_000L + 272_000L, // 04:32
            rawMessage = "This region will restart for rolling maintenance.",
            notificationId = "alert:restart:1",
            updatedAtMs = 1_000_000L,
        )

        var teleportedLandmark: RegionRestartLandmarkOption? = null
        var teleportHomeClicked = false
        var stayClicked = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                RegionRestartEvacuationSheet(
                    record = sampleRestartRecord(),
                    restartState = restartState,
                    landmarks = landmarks,
                    onTeleportToLandmark = { teleportedLandmark = it },
                    onTeleportHome = { teleportHomeClicked = true },
                    onStay = { stayClicked = true },
                    onDismiss = {},
                    nowMsProvider = { nowMs.get() },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("region_restart_headline").assertTextContains("Caledon Oxbridge is restarting")
        val _ = composeRule.onNodeWithTag("region_restart_countdown").assertTextContains("04:32")

        // Advance 1 second on Compose's test clock and verify live countdown tick
        nowMs.addAndGet(1_000L)
        composeRule.mainClock.advanceTimeBy(1_050L)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("region_restart_countdown").assertTextContains("04:31")

        // Advance another second
        nowMs.addAndGet(1_000L)
        composeRule.mainClock.advanceTimeBy(1_050L)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("region_restart_countdown").assertTextContains("04:30")

        // Verify 48dp minimum touch targets on controls
        val _ = composeRule.onNodeWithTag("region_restart_landmark_selector").performScrollTo().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("region_restart_teleport_landmark").performScrollTo().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("region_restart_teleport_home").performScrollTo().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("region_restart_stay").performScrollTo().assertHeightIsAtLeast(48.dp)

        // Open landmark selector, pick second landmark, and tap Teleport to Landmark
        val selectorNode = composeRule.onNodeWithTag("region_restart_landmark_selector")
        val _ = selectorNode
            .performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.DropdownList))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = selectorNode
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        val _ = composeRule.onNodeWithTag("region_restart_landmark_option_$ahernAssetId").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = selectorNode
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))

        val _ = composeRule.onNodeWithTag("region_restart_teleport_landmark").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(ahernAssetId, teleportedLandmark?.assetId)
        assertEquals("Ahern Courtyard", teleportedLandmark?.name)

        val _ = composeRule.onNodeWithTag("region_restart_teleport_home").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("region_restart_stay").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(teleportHomeClicked)
        assertTrue(stayClicked)
    }

    @Test
    fun restartSheetKeepsTeleportHomeStayAndDismissFunctionalWithoutLandmarks() {
        var teleportHomeCount = 0
        var stayCount = 0
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                RegionRestartEvacuationSheet(
                    record = sampleRestartRecord(),
                    restartState = RegionRestartState(
                        regionName = "Da Boom",
                        restartAtMs = null,
                        rawMessage = "Da Boom is shutting down for maintenance.",
                        notificationId = "alert:restart:1",
                        updatedAtMs = 1_000_000L,
                    ),
                    landmarks = emptyList(),
                    onTeleportToLandmark = {},
                    onTeleportHome = { teleportHomeCount++ },
                    onStay = { stayCount++ },
                    onDismiss = { dismissCount++ },
                )
            }
        }

        composeRule.onNodeWithTag("region_restart_landmark_selector").assertDoesNotExist()
        composeRule.onNodeWithTag("region_restart_teleport_landmark").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("region_restart_teleport_home")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("region_restart_stay")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("region_restart_dismiss")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(1, teleportHomeCount)
        assertEquals(1, stayCount)
        assertEquals(1, dismissCount)
    }

    @Test
    fun notificationCenterRestartCardDisplaysLiveCountdownAndLandmarkEvacuation() {
        val nowMs = AtomicLong(5_000_000L)
        val landmarkAssetId = UUID.randomUUID()
        val landmarks = listOf(
            RegionRestartLandmarkOption(
                itemId = UUID.randomUUID(),
                assetId = landmarkAssetId,
                name = "Bay City Harbor",
                isFavorite = true,
            ),
        )
        var selectedForTeleport: RegionRestartLandmarkOption? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                NotificationRegionRestartEvacuationSection(
                    item = sampleRestartRecord("alert:notif:1"),
                    restartState = RegionRestartState(
                        regionName = "Caledon Oxbridge",
                        restartAtMs = 5_000_000L + 90_000L, // 01:30
                        rawMessage = "Region will restart in 90 seconds.",
                        notificationId = "alert:notif:1",
                        updatedAtMs = 5_000_000L,
                    ),
                    landmarks = landmarks,
                    isConnected = true,
                    onTeleportToLandmark = { selectedForTeleport = it },
                    onTeleportHome = {},
                    onStay = {},
                    onDismiss = {},
                    nowMsProvider = { nowMs.get() },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notif_region_restart_countdown").assertTextContains("01:30")
        nowMs.addAndGet(1_000L)
        composeRule.mainClock.advanceTimeBy(1_050L)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notif_region_restart_countdown").assertTextContains("01:29")

        val _ = composeRule.onNodeWithTag("notif_region_restart_landmark_selector").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("notif_region_restart_teleport_landmark")
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(landmarkAssetId, selectedForTeleport?.assetId)
    }

    @Test
    fun stickyRestartBannerRendersCapsuleBadgeWithoutAssertiveLiveRegionAnd48dpActions() {
        val nowMs = AtomicLong(2_000_000L)
        var teleportHomeCount = 0
        var stayCount = 0
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                RegionRestartCountdownBanner(
                    restartState = RegionRestartState(
                        regionName = "Caledon Oxbridge",
                        restartAtMs = 2_000_000L + 125_000L, // 02:05
                        rawMessage = "Region will restart in 2 minutes.",
                        notificationId = "alert:banner:1",
                        updatedAtMs = 2_000_000L,
                    ),
                    isConnected = true,
                    onTeleportHome = { teleportHomeCount++ },
                    onStay = { stayCount++ },
                    onDismiss = { dismissCount++ },
                    nowMsProvider = { nowMs.get() },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("region_restart_countdown_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("region_restart_banner_headline")
            .assertTextContains("Caledon Oxbridge is restarting")
        val _ = composeRule.onNodeWithTag("region_restart_banner_message")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        val _ = composeRule.onNodeWithTag("region_restart_banner_countdown")
            .assertIsDisplayed()
            .assertTextContains("02:05")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))

        nowMs.addAndGet(1_000L)
        composeRule.mainClock.advanceTimeBy(1_050L)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("region_restart_banner_countdown").assertTextContains("02:04")

        val _ = composeRule.onNodeWithTag("region_restart_banner_teleport_home")
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("region_restart_banner_stay")
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("region_restart_banner_dismiss")
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(1, teleportHomeCount)
        assertEquals(1, stayCount)
        assertEquals(1, dismissCount)
    }

    @Test
    fun stickyRestartBannerWithoutRawMessageExposesAssertiveLiveRegionOnHeadline() {
        val nowMs = AtomicLong(2_000_000L)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                RegionRestartCountdownBanner(
                    restartState = RegionRestartState(
                        regionName = "Caledon Oxbridge",
                        restartAtMs = 2_000_000L + 60_000L,
                        rawMessage = "",
                        notificationId = "alert:banner:2",
                        updatedAtMs = 2_000_000L,
                    ),
                    isConnected = true,
                    onTeleportHome = {},
                    onStay = {},
                    onDismiss = {},
                    nowMsProvider = { nowMs.get() },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("region_restart_banner_headline")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        val _ = composeRule.onNodeWithTag("region_restart_banner_countdown")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
    }

    @Test
    fun notificationCenterTeleportHomeOmitsSelectedSemanticsWithAndWithoutLandmarks() {
        val landmarksState = androidx.compose.runtime.mutableStateOf<List<RegionRestartLandmarkOption>>(emptyList())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                NotificationRegionRestartEvacuationSection(
                    item = sampleRestartRecord("alert:notif:selected"),
                    restartState = RegionRestartState(
                        regionName = "Caledon Oxbridge",
                        restartAtMs = 5_000_000L + 90_000L,
                        rawMessage = "Region will restart in 90 seconds.",
                        notificationId = "alert:notif:selected",
                        updatedAtMs = 5_000_000L,
                    ),
                    landmarks = landmarksState.value,
                    isConnected = true,
                    onTeleportToLandmark = {},
                    onTeleportHome = {},
                    onStay = {},
                    onDismiss = {},
                    nowMsProvider = { 5_000_000L },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notif_region_restart_teleport_home")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))

        landmarksState.value = listOf(
            RegionRestartLandmarkOption(
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Bay City Harbor",
                isFavorite = true,
            ),
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notif_region_restart_teleport_home")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
    }

    @Test
    fun notificationCenterRegionTitleWrapsWithoutTruncationAt2xFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(modifier = Modifier.width(320.dp)) {
                        NotificationRegionRestartEvacuationSection(
                            item = sampleRestartRecord("alert:notif:wrap"),
                            restartState = RegionRestartState(
                                regionName = "Caledon Oxbridge University North Quadrant",
                                restartAtMs = 5_000_000L + 90_000L,
                                rawMessage = "Region will restart in 90 seconds.",
                                notificationId = "alert:notif:wrap",
                                updatedAtMs = 5_000_000L,
                            ),
                            landmarks = emptyList(),
                            isConnected = true,
                            onTeleportToLandmark = {},
                            onTeleportHome = {},
                            onStay = {},
                            onDismiss = {},
                            nowMsProvider = { 5_000_000L },
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val titleNode = composeRule.onNodeWithTag("notif_region_restart_region_title")
            .assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        val getTextLayout = titleNode.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertTrue("Expected GetTextLayoutResult on region title", getTextLayout != null)
        val _ = getTextLayout?.invoke(layouts)
        assertTrue("Expected at least one TextLayoutResult for region title", layouts.isNotEmpty())
        assertTrue(
            "Expected region title not to clamp maxLines to 1",
            layouts.all { it.layoutInput.maxLines == Int.MAX_VALUE },
        )
        assertTrue(
            "Expected region title not to use TextOverflow.Ellipsis",
            layouts.all { it.layoutInput.overflow != TextOverflow.Ellipsis },
        )
        assertFalse(
            "Expected region title to wrap without truncation at 2.0x font scale",
            layouts.any { layout ->
                layout.didOverflowHeight ||
                    (0 until layout.lineCount).any { line ->
                        layout.isLineEllipsized(line) ||
                            (layout.getLineRight(line) - layout.getLineLeft(line)) > layout.size.width + 1f
                    }
            },
        )
        val _ = composeRule.onNodeWithTag("notif_region_restart_countdown").assertIsDisplayed()
    }

    @Test
    fun swissGridLandmarkPickerKeepsNeutralFillAndFourSidedOutlineWithoutTopOnlyRule() {
        val landmarks = listOf(
            RegionRestartLandmarkOption(
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Bay City Harbor",
                isFavorite = true,
            ),
            RegionRestartLandmarkOption(
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Ahern Courtyard",
                isFavorite = false,
            ),
        )
        lateinit var capturedLook: ResolvedLook
        lateinit var capturedCs: ColorScheme

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                capturedLook = LocalLinkpointLook.current
                capturedCs = MaterialTheme.colorScheme
                RegionRestartEvacuationSheet(
                    record = sampleRestartRecord("alert:restart:swiss"),
                    restartState = RegionRestartState(
                        regionName = "Caledon Oxbridge",
                        restartAtMs = 1_000_000L + 180_000L,
                        rawMessage = "This region will restart for rolling maintenance.",
                        notificationId = "alert:restart:swiss",
                        updatedAtMs = 1_000_000L,
                    ),
                    landmarks = landmarks,
                    onTeleportToLandmark = {},
                    onTeleportHome = {},
                    onStay = {},
                    onDismiss = {},
                    nowMsProvider = { 1_000_000L },
                )
            }
        }
        composeRule.waitForIdle()

        val selectorNode = composeRule.onNodeWithTag("region_restart_landmark_selector")
        val _ = selectorNode.performScrollTo().assertIsDisplayed()

        // Collapsed state: neutral fill + 4-sided unfocused outline, no top-only rule.
        val collapsedSemantics = selectorNode.fetchSemanticsNode()
        assertTrue(
            "Swiss Grid landmark picker collapsed must keep surfaceContainerLowest fill",
            collapsedSemantics.observedBackgroundColors().contains(capturedCs.surfaceContainerLowest),
        )
        val collapsedBorder = requireNotNull(resolveThemedDropdownSelectorBorder(look = capturedLook, expanded = false))
        assertEquals(
            "Swiss Grid landmark picker collapsed must draw 4-sided unfocused border",
            listOf(ObservedBorder(width = collapsedBorder.width, color = capturedLook.inputUnfocusedBorder, shape = capturedLook.inputShape)),
            collapsedSemantics.observedBorders(),
        )

        val (collapsedStyle, collapsedPolicy) = resolveThemedSurfacePolicy(
            look = capturedLook,
            colorScheme = capturedCs,
            glassEnabled = false,
            role = ThemedSurfaceRole.TILE,
            shape = capturedLook.inputShape,
            containerColor = capturedCs.surfaceContainerLowest,
            border = collapsedBorder,
            allowRuleBorderRouting = false,
            allowNeutralCardFillNormalization = false,
        )
        val collapsedRule = resolveThemedSurfaceRuleStyle(
            look = capturedLook,
            role = ThemedSurfaceRole.TILE,
            useDefaultBorder = true,
            border = collapsedBorder,
            borderColor = null,
            containerColor = capturedCs.surfaceContainerLowest,
            colorScheme = capturedCs,
            allowRuleBorderRouting = false,
        )
        assertEquals(capturedCs.surfaceContainerLowest, collapsedStyle.containerColor)
        assertEquals(collapsedBorder, collapsedPolicy.surfaceBorder)
        assertEquals(0.dp, collapsedRule.topRuleWidth)
        assertEquals(0.dp, collapsedRule.bottomRuleWidth)

        // Expanded state: neutral fill + 4-sided focused outline.
        val _ = selectorNode.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val expandedSemantics = selectorNode.fetchSemanticsNode()
        val expandedBorder = requireNotNull(resolveThemedDropdownSelectorBorder(look = capturedLook, expanded = true))
        assertTrue(
            "Swiss Grid landmark picker expanded must keep surfaceContainerLowest fill",
            expandedSemantics.observedBackgroundColors().contains(capturedCs.surfaceContainerLowest),
        )
        assertEquals(
            "Swiss Grid landmark picker expanded must draw 4-sided focused border",
            listOf(ObservedBorder(width = expandedBorder.width, color = capturedLook.inputFocusedBorder, shape = capturedLook.inputShape)),
            expandedSemantics.observedBorders(),
        )
    }

    @Test
    fun tonalLandmarkPickerStaysBorderlessWhenNotHighContrast() {
        val landmarks = listOf(
            RegionRestartLandmarkOption(
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Bay City Harbor",
                isFavorite = true,
            ),
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                RegionRestartEvacuationSheet(
                    record = sampleRestartRecord("alert:restart:tonal"),
                    restartState = RegionRestartState(
                        regionName = "Caledon Oxbridge",
                        restartAtMs = 1_000_000L + 180_000L,
                        rawMessage = "This region will restart for rolling maintenance.",
                        notificationId = "alert:restart:tonal",
                        updatedAtMs = 1_000_000L,
                    ),
                    landmarks = landmarks,
                    onTeleportToLandmark = {},
                    onTeleportHome = {},
                    onStay = {},
                    onDismiss = {},
                    nowMsProvider = { 1_000_000L },
                )
            }
        }
        composeRule.waitForIdle()

        val selectorNode = composeRule.onNodeWithTag("region_restart_landmark_selector")
        val _ = selectorNode.performScrollTo().assertIsDisplayed()
        assertTrue(
            "Material tonal landmark picker must stay borderless when collapsed",
            selectorNode.fetchSemanticsNode().observedBorders().isEmpty(),
        )
        val _ = selectorNode.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(
            "Material tonal landmark picker must stay borderless when expanded",
            selectorNode.fetchSemanticsNode().observedBorders().isEmpty(),
        )
    }
}
