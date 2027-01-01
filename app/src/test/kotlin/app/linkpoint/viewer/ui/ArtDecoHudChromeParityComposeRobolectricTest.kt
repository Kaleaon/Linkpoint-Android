package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.world.ExternalPresentationState
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behavioral Compose Robolectric tests for Art Deco (`NavChrome.LEFT_RAIL`) chrome parity across
 * [WorldTouchCockpit] and [DesktopCameraHud].
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp")
class ArtDecoHudChromeParityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun worldTouchCockpitRendersArtDecoHeaderRuleAndDividerAndSuppressesHeaderBorder() {
        val decoPalette = Palettes.byKey("deco")
        val artDecoLook = LookResolver.resolve(
            LayoutPacks.RULE_RAIL,
            buildLinkpointColorScheme(decoPalette, LayoutPacks.RULE_RAIL),
            buildLinkpointExtraColors(decoPalette, LayoutPacks.RULE_RAIL),
        )
        val headerStyle = resolveTouchCockpitHeaderFrameStyle(
            navChrome = LayoutPacks.RULE_RAIL.navChrome,
            fallbackBorder = artDecoLook.viewportOverlayBorder,
        )
        assertNull(
            "Art Deco TouchCockpitHeader must keep viewportOverlayBorder suppressed",
            headerStyle.border,
        )

        val cameraRig = CameraRig()
        var activePack by mutableStateOf(LayoutPacks.RULE_RAIL)
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 1,
            activeDisplayName = "Grand Ballroom Display",
            activeDisplayWidthPx = 1920,
            activeDisplayHeightPx = 1080,
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = decoPalette, layout = activePack) {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = {},
                    chatContent = { Text("Chat") },
                    radarContent = { Text("Radar") },
                    inventoryContent = { Text("Inventory") },
                    phototoolsContent = { Text("Phototools") },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_touch_cockpit_art_deco_header_rule")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(6.dp)
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_art_deco_header_divider")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(6.dp)
        composeRule.onNodeWithTag("world_touch_cockpit_stargate_chevron_accent").assertDoesNotExist()
        composeRule.onNodeWithTag("world_touch_cockpit_pipboy_telemetry_rule").assertDoesNotExist()
        composeRule.onNodeWithTag("world_touch_cockpit_cyberpunk_telemetry_rule").assertDoesNotExist()

        for (siblingPack in listOf(LayoutPacks.DEFAULT, LayoutPacks.STARGATE, LayoutPacks.CYBERPUNK)) {
            composeRule.runOnIdle { activePack = siblingPack }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_touch_cockpit_art_deco_header_rule").assertDoesNotExist()
            composeRule.onNodeWithTag("world_touch_cockpit_art_deco_header_divider").assertDoesNotExist()
        }
    }

    @Test
    fun desktopCameraHudRendersArtDecoRuleDividerBetweenTitleAndGrid() {
        val decoPalette = Palettes.byKey("deco")
        var activePack by mutableStateOf(LayoutPacks.RULE_RAIL)

        composeRule.setContent {
            LinkpointTheme(palette = decoPalette, layout = activePack) {
                Box(modifier = Modifier.fillMaxSize()) {
                    DesktopCameraHud(
                        camMode = CameraMode.ORBIT,
                        onAction = {},
                        onClose = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_camera_hud_art_deco_divider")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(6.dp)
        composeRule.onNodeWithTag("desktop_camera_hud_stargate_divider").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_camera_hud_header_divider").assertDoesNotExist()

        for (siblingPack in listOf(LayoutPacks.DEFAULT, LayoutPacks.LCARS, LayoutPacks.MAC_AQUA, LayoutPacks.STARGATE)) {
            composeRule.runOnIdle { activePack = siblingPack }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_camera_hud_art_deco_divider").assertDoesNotExist()
        }
    }

    @Test
    fun worldTouchCockpitRendersArtDecoHeaderRuleAndDividerInRtl() {
        val decoPalette = Palettes.byKey("deco")
        val cameraRig = CameraRig()
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 1,
            activeDisplayName = "Grand Ballroom Display",
            activeDisplayWidthPx = 1920,
            activeDisplayHeightPx = 1080,
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(palette = decoPalette, layout = LayoutPacks.RULE_RAIL) {
                    WorldTouchCockpit(
                        presentationState = presentationState,
                        cameraRig = cameraRig,
                        bodyYawRadiansProvider = { 0f },
                        onToggleShowWornHuds = {},
                        onExitTheaterMode = {},
                        chatContent = { Text("Chat") },
                        radarContent = { Text("Radar") },
                        inventoryContent = { Text("Inventory") },
                        phototoolsContent = { Text("Phototools") },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_touch_cockpit_art_deco_header_rule")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(6.dp)
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_art_deco_header_divider")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(6.dp)
        composeRule.onNodeWithTag("world_touch_cockpit_stargate_chevron_accent").assertDoesNotExist()
        composeRule.onNodeWithTag("world_touch_cockpit_pipboy_telemetry_rule").assertDoesNotExist()
        composeRule.onNodeWithTag("world_touch_cockpit_cyberpunk_telemetry_rule").assertDoesNotExist()
    }

    @Test
    fun desktopCameraHudRendersArtDecoRuleDividerInRtl() {
        val decoPalette = Palettes.byKey("deco")

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(palette = decoPalette, layout = LayoutPacks.RULE_RAIL) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        DesktopCameraHud(
                            camMode = CameraMode.ORBIT,
                            onAction = {},
                            onClose = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_camera_hud_art_deco_divider")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(6.dp)
        composeRule.onNodeWithTag("desktop_camera_hud_stargate_divider").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_camera_hud_header_divider").assertDoesNotExist()
    }
}
