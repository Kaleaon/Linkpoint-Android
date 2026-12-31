package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.TextureConsoleEntry
import app.linkpoint.core.diagnostics.TextureConsoleSnapshot
import app.linkpoint.core.diagnostics.TextureConsoleStreamState
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.RegionRestartState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.input.GamepadLiveState
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class TerminalFeatureScreenBorderTokensRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun extractNodeBorderColors(layoutInfo: LayoutInfo): List<Color> = layoutInfo.getModifierInfo().mapNotNull { modInfo ->
        val modifier = modInfo.modifier
        if (!modifier.javaClass.name.contains("BorderModifier")) return@mapNotNull null
        val brushField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("brush") }.getOrNull() }
            .firstOrNull() ?: return@mapNotNull null
        brushField.isAccessible = true
        (brushField.get(modifier) as? SolidColor)?.value
    }

    private fun extractSubtreeBorderColors(layoutInfo: LayoutInfo): List<Color> {
        val out = mutableListOf<LayoutInfo>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(layoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            out += current
            val childrenMethod = runCatching { current.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: runCatching { current.javaClass.getMethod("getChildren") }.getOrNull()
            val children = childrenMethod?.invoke(current) as? List<*>
            children?.filterIsInstance<LayoutInfo>()?.let(queue::addAll)
        }
        return out.flatMap(::extractNodeBorderColors)
    }

    @Test
    fun profileHeroBannerUsesTerminalPrimaryBorderInsteadOfOutlineVariant() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val testAvatarId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PROFILE, "2nd_life")
        val ink = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL)

        composeRule.setContent {
            LinkpointTheme(palette = ink, layout = LayoutPacks.TERMINAL) {
                ProfileScreen(
                    host = app.host,
                    selfIdOverride = testAvatarId,
                    loadProfile = {
                        AvatarProfile(
                            id = testAvatarId,
                            about = "Terminal wireframe profile",
                            bornOn = "01/01/2020",
                            partnerId = null,
                            profileUrl = "https://example.org/terminal",
                            flags = ProfileFlagBits.ONLINE or ProfileFlagBits.ALLOW_PUBLISH,
                        )
                    },
                    loadPicks = { emptyList() },
                )
            }
        }
        composeRule.waitForIdle()

        val bannerNode = composeRule.onNodeWithTag("profile_hero_banner")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val bannerBorders = extractNodeBorderColors(bannerNode.layoutInfo)
        assertTrue(
            "Terminal profile_hero_banner must use primary border (${cs.primary}), got $bannerBorders",
            cs.primary in bannerBorders,
        )
        assertFalse(
            "Terminal profile_hero_banner must not use outlineVariant (${cs.outlineVariant}), got $bannerBorders",
            cs.outlineVariant in bannerBorders,
        )
    }

    @Test
    fun textureConsoleVramBarAndUnfrozenFreezeButtonUseTerminalPrimaryBorder() {
        val ink = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL)
        val snapshot = TextureConsoleSnapshot(
            entries = listOf(
                TextureConsoleEntry(
                    id = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"),
                    width = 512,
                    height = 512,
                    targetMaxDimension = 512,
                    streamState = TextureConsoleStreamState.POOLED_FULL,
                    priorityTier = TextureConsoleEntry.TIER_SELF_AVATAR,
                    distanceMeters = 1.5f,
                    isPreviewMip = false,
                    residentGpuBytes = 512L * 512L * 4L,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = ink, layout = LayoutPacks.TERMINAL) {
                TextureConsoleSheet(
                    snapshot = snapshot,
                    trackedGpuMb = 224,
                    vramBudgetMb = 256,
                    assetTelemetry = null,
                    streamerStats = null,
                    isFrozen = false,
                    onToggleFreeze = {},
                    onEvictTexture = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val vramBarBorders = extractNodeBorderColors(
            composeRule.onNodeWithTag("texture_console_vram_bar").assertIsDisplayed().fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Terminal texture_console_vram_bar must use primary border (${cs.primary}), got $vramBarBorders",
            cs.primary in vramBarBorders,
        )
        assertFalse(
            "Terminal texture_console_vram_bar must not use outlineVariant (${cs.outlineVariant}), got $vramBarBorders",
            cs.outlineVariant in vramBarBorders,
        )

        val freezeButtonBorders = extractSubtreeBorderColors(
            composeRule.onNodeWithTag("texture_console_freeze_button").assertIsDisplayed().fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Terminal unfrozen texture_console_freeze_button must use primary border (${cs.primary}), got $freezeButtonBorders",
            cs.primary in freezeButtonBorders,
        )
        assertFalse(
            "Terminal unfrozen texture_console_freeze_button must not use outlineVariant (${cs.outlineVariant}), got $freezeButtonBorders",
            cs.outlineVariant in freezeButtonBorders,
        )
    }

    @Test
    fun controllerMappingDeckUsesTerminalPrimaryBorderInsteadOfOutlineVariant() {
        val ink = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL)

        composeRule.setContent {
            LinkpointTheme(palette = ink, layout = LayoutPacks.TERMINAL) {
                VisualGameControllerPanel(
                    config = InputConfig(),
                    connectedGamepads = emptyList(),
                    liveState = GamepadLiveState(),
                    selectedButtonCode = null,
                    onSelectButton = {},
                    onApplyPreset = {},
                    onChangeLeftStickMode = {},
                    onClearAllGamepad = {},
                )
            }
        }
        composeRule.waitForIdle()

        val diagramBorders = extractSubtreeBorderColors(
            composeRule.onNodeWithTag("visual_controller_diagram").assertIsDisplayed().fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Terminal visual_controller_diagram deck must use primary border (${cs.primary}), got $diagramBorders",
            cs.primary in diagramBorders,
        )
        assertFalse(
            "Terminal visual_controller_diagram deck must not use outlineVariant (${cs.outlineVariant}), got $diagramBorders",
            cs.outlineVariant in diagramBorders,
        )
    }

    @Test
    fun regionRestartEnabledOutlinedButtonsUseTerminalPrimaryBorder() {
        val ink = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL)
        val record = NotificationRecord(
            id = "alert:restart:terminal",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "Simulator Alert",
            body = "Region restart in progress.",
            timestampMs = 1_000_000L,
            status = NotificationStatus.UNREAD,
            sessionBound = true,
        )
        val restartState = RegionRestartState(
            regionName = "Terminal Grid",
            restartAtMs = 1_000_000L + 180_000L,
            rawMessage = "Region restart in progress.",
            notificationId = "alert:restart:terminal",
            updatedAtMs = 1_000_000L,
        )

        composeRule.setContent {
            LinkpointTheme(palette = ink, layout = LayoutPacks.TERMINAL) {
                RegionRestartEvacuationSheet(
                    record = record,
                    restartState = restartState,
                    landmarks = emptyList(),
                    onTeleportToLandmark = {},
                    onTeleportHome = {},
                    onStay = {},
                    onDismiss = {},
                    nowMsProvider = { 1_000_000L },
                )
            }
        }
        composeRule.waitForIdle()

        val stayBorders = extractSubtreeBorderColors(
            composeRule.onNodeWithTag("region_restart_stay").performScrollTo().fetchSemanticsNode().layoutInfo,
        )
        val dismissBorders = extractSubtreeBorderColors(
            composeRule.onNodeWithTag("region_restart_dismiss").performScrollTo().fetchSemanticsNode().layoutInfo,
        )

        assertTrue(
            "Terminal region_restart_stay must use primary border (${cs.primary}), got $stayBorders",
            cs.primary in stayBorders,
        )
        assertFalse(
            "Terminal region_restart_stay must not use outlineVariant (${cs.outlineVariant}), got $stayBorders",
            cs.outlineVariant in stayBorders,
        )
        assertTrue(
            "Terminal region_restart_dismiss must use primary border (${cs.primary}), got $dismissBorders",
            cs.primary in dismissBorders,
        )
        assertFalse(
            "Terminal region_restart_dismiss must not use outlineVariant (${cs.outlineVariant}), got $dismissBorders",
            cs.outlineVariant in dismissBorders,
        )
    }
}
