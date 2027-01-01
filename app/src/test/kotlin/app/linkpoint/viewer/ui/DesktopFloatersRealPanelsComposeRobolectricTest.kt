package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AccountMaturityState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.MaturityRating
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportMessages
import app.linkpoint.core.model.TeleportPresentationMode
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.voice.VoiceController
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.TimeZone
import java.util.UUID

/**
 * Real-panel Compose Robolectric verification for [DesktopFloatersHost] at `w1440dp-h900dp-land`.
 *
 * Mounts all 21 dedicated [DesktopFloaterContentTarget] panels (including `bridgeExtra` panel
 * `voice`) without `panelContentOverride` so real [DesktopFloaterPanelContent] screens render
 * inside [FloaterWindowFrame] across `polished` plus contrasting chrome packs (`lcars`, `win95`).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1440dp-h900dp-land")
class DesktopFloatersRealPanelsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var host: ViewerHost
    private lateinit var previousTimeZone: TimeZone

    @Before
    fun setUp() {
        previousTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        host = ViewerHost(app)
        host.updateLayoutViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        for (def in LpLayoutModel.REGISTRY) {
            if (def.id != "world_3d") {
                host.closeLayoutPanel(def.id)
            }
        }
    }

    @After
    fun tearDown() {
        host.close()
        TimeZone.setDefault(previousTimeZone)
    }

    @Test
    fun realPanelListCoversEveryDedicatedDesktopFloaterContentTarget() {
        val expectedTargets = DesktopFloaterContentTarget.entries.filterTo(linkedSetOf()) {
            it != DesktopFloaterContentTarget.MORE_FALLBACK
        }
        val mappedTargets = REAL_PANEL_IDS.map(::resolveDesktopFloaterContentTarget)
        assertEquals(
            "REAL_PANEL_IDS must have one panel ID per dedicated DesktopFloaterContentTarget without duplicates",
            expectedTargets.size,
            REAL_PANEL_IDS.size,
        )
        assertEquals(
            "Every DesktopFloaterContentTarget except MORE_FALLBACK must map to a tested panel ID in REAL_PANEL_IDS",
            expectedTargets,
            mappedTargets.toSet(),
        )
    }

    @Test
    fun allTwentyOneDedicatedPanelsRenderRealContentAcrossContrastingChromePacks() {
        val viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        var activePackKey by mutableStateOf(CHROME_PACK_KEYS.first())

        composeRule.setContent {
            key(activePackKey) {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(
                        palette = Palettes.byKey("ink"),
                        layout = LayoutPacks.byKey(activePackKey),
                    ) {
                        DesktopFloatersHost(
                            host = host,
                            mountWorldViewport = true,
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("real_panels_world_viewport"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (packKey in CHROME_PACK_KEYS) {
            if (activePackKey != packKey) {
                composeRule.runOnIdle {
                    activePackKey = packKey
                }
                composeRule.waitForIdle()
            }

            for (panelId in REAL_PANEL_IDS) {
                val panelState = requireNotNull(host.layoutState.value.panels[panelId]) {
                    "Expected layout state entry for desktop floater '$panelId'"
                }
                val resolved = resolveDesktopFloaterRect(
                    panelId = panelId,
                    panelState = panelState.copy(floatRectDp = null),
                    viewport = viewport,
                    packKey = packKey,
                )

                composeRule.runOnIdle {
                    host.floatLayoutPanel(panelId, resolved)
                }
                composeRule.waitForIdle()

                val floaterNode = composeRule.onNodeWithTag("desktop_floater_$panelId")
                val _ = floaterNode.assertIsDisplayed()

                val bodyNode = composeRule.onNodeWithTag("floater_body_$panelId", useUnmergedTree = true)
                val _ = bodyNode.assertIsDisplayed()

                val bounds = floaterNode.getUnclippedBoundsInRoot()
                assertTrue(
                    "[$packKey/$panelId] left (${bounds.left}) must be >= 0dp",
                    bounds.left.value >= -0.5f,
                )
                assertTrue(
                    "[$packKey/$panelId] top (${bounds.top}) must be >= 0dp",
                    bounds.top.value >= -0.5f,
                )
                assertTrue(
                    "[$packKey/$panelId] right (${bounds.right}) must be <= ${DESKTOP_WIDTH_DP}dp",
                    bounds.right.value <= DESKTOP_WIDTH_DP + 0.5f,
                )
                assertTrue(
                    "[$packKey/$panelId] bottom (${bounds.bottom}) must be <= ${DESKTOP_HEIGHT_DP}dp",
                    bounds.bottom.value <= DESKTOP_HEIGHT_DP + 0.5f,
                )
                assertTrue(
                    "[$packKey/$panelId] width (${bounds.width}) must be >= ${LayoutPackStateController.MIN_FLOATER_WIDTH_DP}dp",
                    bounds.width.value >= LayoutPackStateController.MIN_FLOATER_WIDTH_DP - 0.5f,
                )
                assertTrue(
                    "[$packKey/$panelId] height (${bounds.height}) must be >= ${LayoutPackStateController.MIN_FLOATER_HEIGHT_DP}dp",
                    bounds.height.value >= LayoutPackStateController.MIN_FLOATER_HEIGHT_DP - 0.5f,
                )

                val bodyBounds = bodyNode.getUnclippedBoundsInRoot()
                assertTrue(
                    "[$packKey/$panelId] body width (${bodyBounds.width}) must be > 0dp",
                    bodyBounds.width.value > 0f,
                )
                assertTrue(
                    "[$packKey/$panelId] body height (${bodyBounds.height}) must be > 0dp",
                    bodyBounds.height.value > 0f,
                )

                val bodySemantics = bodyNode.fetchSemanticsNode()
                val descendantCount = countDescendants(bodySemantics)
                assertTrue(
                    "[$packKey/$panelId] floater_body_$panelId must mount non-empty real screen content (found $descendantCount descendants)",
                    descendantCount > 0,
                )
                assertTrue(
                    "[$packKey/$panelId] floater_body_$panelId must contain visible text, content description, or tagged screen nodes",
                    hasVisibleRealContent(bodySemantics),
                )

                val canClose = LpLayoutModel.def(panelId)?.canClose == true
                composeRule.runOnIdle {
                    if (canClose) {
                        host.closeLayoutPanel(panelId)
                    } else {
                        host.minimiseLayoutPanel(panelId)
                    }
                }
                composeRule.waitForIdle()
                if (canClose) {
                    assertFalse(
                        "[$packKey/$panelId] panel must close cleanly before next iteration",
                        host.layoutState.value.panels[panelId]?.open == true,
                    )
                } else {
                    assertTrue(
                        "[$packKey/$panelId] non-closable panel must minimise cleanly before next iteration",
                        host.layoutState.value.panels[panelId]?.minimised == true,
                    )
                }
            }
        }
    }

    @Test
    fun profileFloaterDisplaysHostProfileTargetAndOpenMyProfileResetsItAcrossChromePacks() {
        val viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        var activePackKey by mutableStateOf(CHROME_PACK_KEYS.first())

        composeRule.setContent {
            key(activePackKey) {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(
                        palette = Palettes.byKey("ink"),
                        layout = LayoutPacks.byKey(activePackKey),
                    ) {
                        DesktopFloatersHost(
                            host = host,
                            mountWorldViewport = true,
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("real_panels_world_viewport"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val otherResidentId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val otherResidentName = "Avery Linden"

        for (packKey in CHROME_PACK_KEYS) {
            if (activePackKey != packKey) {
                composeRule.runOnIdle {
                    activePackKey = packKey
                }
                composeRule.waitForIdle()
            }

            val profileState = requireNotNull(host.layoutState.value.panels["profile"])
            val resolvedRect = resolveDesktopFloaterRect(
                panelId = "profile",
                panelState = profileState.copy(floatRectDp = null),
                viewport = viewport,
                packKey = packKey,
            )

            composeRule.runOnIdle {
                host.profileTarget.value = otherResidentId to otherResidentName
                host.floatLayoutPanel("profile", resolvedRect)
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("desktop_floater_profile").assertIsDisplayed()
            assertTrue(
                "[$packKey] Profile floater must display non-self host.profileTarget resident name '$otherResidentName'",
                composeRule.onAllNodesWithText(otherResidentName, substring = true, useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty(),
            )

            composeRule.runOnIdle {
                executeDesktopMenuAction(
                    action = DesktopMenuAction.OpenMyProfile,
                    host = host,
                    session = host.session,
                    onOpenAppearance = {},
                    onSelectDestination = {},
                    onToggleFloater = {},
                    isDesktopFloatersMode = true,
                    onOpenFloater = { floaterId -> host.floatLayoutPanel(floaterId, resolvedRect) },
                )
            }
            composeRule.waitForIdle()

            assertNull(
                "[$packKey] OpenMyProfile in desktop floaters mode must clear host.profileTarget",
                host.profileTarget.value,
            )
            assertTrue(
                "[$packKey] Profile floater must stop showing the previous non-self resident after OpenMyProfile",
                composeRule.onAllNodesWithText(otherResidentName, substring = true, useUnmergedTree = true)
                    .fetchSemanticsNodes().isEmpty(),
            )
            val ownLabel = host.activeAccountLabel()
            assertTrue(
                "[$packKey] Profile floater must display signed-in user label '$ownLabel' after OpenMyProfile",
                composeRule.onAllNodesWithText(ownLabel, substring = true, useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty(),
            )

            composeRule.runOnIdle {
                host.closeLayoutPanel("profile")
            }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun settingsFloaterInlineSubscreensBackNavigationDeveloperToolsAndCloseResetWorkAcrossChromePacks() {
        val viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        var activePackKey by mutableStateOf(CHROME_PACK_KEYS.first())

        composeRule.setContent {
            key(activePackKey) {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(
                        palette = Palettes.byKey("ink"),
                        layout = LayoutPacks.byKey(activePackKey),
                    ) {
                        DesktopFloatersHost(
                            host = host,
                            mountWorldViewport = true,
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("real_panels_world_viewport"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        fun openSettingsFloater(packKey: String) {
            val settingsState = requireNotNull(host.layoutState.value.panels["settings"])
            val resolvedRect = resolveDesktopFloaterRect(
                panelId = "settings",
                panelState = settingsState.copy(floatRectDp = null),
                viewport = viewport,
                packKey = packKey,
            )
            composeRule.runOnIdle {
                host.floatLayoutPanel("settings", resolvedRect)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_floater_settings").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_screen_root").assertIsDisplayed()
        }

        fun clickSettingsButton(panelKey: String, buttonTag: String) {
            composeRule.runOnIdle {
                host.openSettingsTargetKey.value = panelKey
            }
            composeRule.waitForIdle()
            if (panelKey == SETTINGS_GRAPHICS_PANEL_KEY && buttonTag == "settings_avatar_render_settings_button") {
                composeRule.onNodeWithTag("settings_prefs_section", useUnmergedTree = true)
                    .performScrollToNode(hasTestTag("settings_graphics_tab_mesh_avatars"))
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("settings_graphics_tab_mesh_avatars", useUnmergedTree = true)
                    .performScrollTo()
                    .performClick()
                composeRule.waitForIdle()
            }
            composeRule.onNodeWithTag("settings_prefs_section", useUnmergedTree = true)
                .performScrollToNode(hasTestTag(buttonTag))
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(buttonTag, useUnmergedTree = true)
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
        }

        fun clickDeveloperButton(buttonTag: String) {
            composeRule.onNode(
                hasScrollAction() and hasAnyAncestor(hasTestTag("desktop_settings_subscreen_developer_settings")),
                useUnmergedTree = true,
            ).performScrollToNode(hasTestTag(buttonTag))
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(buttonTag, useUnmergedTree = true)
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
        }

        val inlineRoutes = listOf(
            Triple(SETTINGS_CONTROLS_PANEL_KEY, "settings_open_controls", "desktop_settings_subscreen_controls"),
            Triple(
                SETTINGS_NOTIFICATIONS_PANEL_KEY,
                "settings_open_sound_notifications_button",
                "desktop_settings_subscreen_sound",
            ),
            Triple(
                SETTINGS_AUDIO_VOICE_PANEL_KEY,
                "settings_audio_voice_open_mixer_button",
                "desktop_settings_subscreen_sound",
            ),
            Triple(
                SETTINGS_GRAPHICS_PANEL_KEY,
                "settings_avatar_render_settings_button",
                "desktop_settings_subscreen_avatar_render_settings",
            ),
            Triple(
                SETTINGS_DIAGNOSTICS_PANEL_KEY,
                "settings_open_developer_settings",
                "desktop_settings_subscreen_developer_settings",
            ),
        )

        for (packKey in CHROME_PACK_KEYS) {
            if (activePackKey != packKey) {
                composeRule.runOnIdle {
                    activePackKey = packKey
                }
                composeRule.waitForIdle()
            }

            openSettingsFloater(packKey)
            val _ = composeRule.onNodeWithTag("subview_tab_settings_prefs", useUnmergedTree = true).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("subview_tab_settings_cache", useUnmergedTree = true).assertIsDisplayed()

            for ((panelKey, buttonTag, subscreenTag) in inlineRoutes) {
                clickSettingsButton(panelKey, buttonTag)
                val _ = composeRule.onNodeWithTag(subscreenTag, useUnmergedTree = true).assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_settings_subscreen_header", useUnmergedTree = true).assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_settings_subscreen_back", useUnmergedTree = true).assertIsDisplayed()
                composeRule.onNodeWithTag("subview_tab_settings_prefs", useUnmergedTree = true).assertDoesNotExist()
                composeRule.onNodeWithTag("subview_tab_settings_cache", useUnmergedTree = true).assertDoesNotExist()

                composeRule.onNodeWithTag("desktop_settings_subscreen_back", useUnmergedTree = true).performClick()
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("settings_screen_root", useUnmergedTree = true).assertIsDisplayed()
                composeRule.onNodeWithTag("desktop_settings_subscreen_header", useUnmergedTree = true).assertDoesNotExist()
                val _ = composeRule.onNodeWithTag("subview_tab_settings_prefs", useUnmergedTree = true).assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("subview_tab_settings_cache", useUnmergedTree = true).assertIsDisplayed()
            }

            // Enter Developer Settings and verify nested inline routes + dedicated desktop floaters.
            clickSettingsButton(SETTINGS_DIAGNOSTICS_PANEL_KEY, "settings_open_developer_settings")
            val _ = composeRule.onNodeWithTag("desktop_settings_subscreen_developer_settings", useUnmergedTree = true)
                .assertIsDisplayed()

            clickDeveloperButton("dev_settings_open_debug_settings_button")
            val _ = composeRule.onNodeWithTag("desktop_settings_subscreen_debug_settings", useUnmergedTree = true)
                .assertIsDisplayed()
            composeRule.onNodeWithTag("desktop_settings_subscreen_back", useUnmergedTree = true).performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_settings_subscreen_developer_settings", useUnmergedTree = true)
                .assertIsDisplayed()

            clickDeveloperButton("dev_settings_open_mcp_agent_button")
            val _ = composeRule.onNodeWithTag("desktop_settings_subscreen_mcp_agent", useUnmergedTree = true)
                .assertIsDisplayed()
            composeRule.onNodeWithTag("desktop_settings_subscreen_back", useUnmergedTree = true).performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_settings_subscreen_developer_settings", useUnmergedTree = true)
                .assertIsDisplayed()

            // Dedicated floaters opened from Developer Settings.
            for ((buttonTag, floaterId) in listOf(
                "dev_settings_open_bug_reports_button" to "diagnostics",
                "dev_open_offline_grid_button" to "offline_grid",
                "dev_open_grid_console_button" to "grid_console",
            )) {
                clickDeveloperButton(buttonTag)
                assertTrue(
                    "[$packKey] Clicking $buttonTag must open dedicated desktop floater '$floaterId'",
                    host.layoutState.value.panels[floaterId]?.open == true,
                )
                val _ = composeRule.onNodeWithTag("desktop_floater_$floaterId").assertIsDisplayed()
                composeRule.runOnIdle {
                    host.closeLayoutPanel(floaterId)
                }
                composeRule.waitForIdle()
            }

            // Closing the settings floater while on a sub-screen must reset the inline back stack to root on reopen.
            composeRule.runOnIdle {
                host.closeLayoutPanel("settings")
            }
            composeRule.waitForIdle()
            assertFalse(
                "[$packKey] settings floater must close cleanly",
                host.layoutState.value.panels["settings"]?.open == true,
            )

            openSettingsFloater(packKey)
            composeRule.onNodeWithTag("desktop_settings_subscreen_header", useUnmergedTree = true).assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_settings_subscreen_developer_settings", useUnmergedTree = true).assertDoesNotExist()

            composeRule.runOnIdle {
                host.closeLayoutPanel("settings")
            }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun settingsFloaterDeepLinkResetsSingleLevelNestedAndMinimizedSubscreensAcrossChromePacks() {
        val viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        var activePackKey by mutableStateOf(CHROME_PACK_KEYS.first())

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                key(activePackKey) {
                    LinkpointTheme(
                        palette = Palettes.byKey("ink"),
                        layout = LayoutPacks.byKey(activePackKey),
                    ) {
                        DesktopFloatersHost(
                            host = host,
                            mountWorldViewport = true,
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("real_panels_world_viewport"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        fun openSettingsFloater(packKey: String) {
            val settingsState = requireNotNull(host.layoutState.value.panels["settings"])
            val resolvedRect = resolveDesktopFloaterRect(
                panelId = "settings",
                panelState = settingsState.copy(floatRectDp = null),
                viewport = viewport,
                packKey = packKey,
            )
            composeRule.runOnIdle {
                host.floatLayoutPanel("settings", resolvedRect)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_floater_settings").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_screen_root").assertIsDisplayed()
        }

        fun clickSettingsButton(panelKey: String, buttonTag: String) {
            composeRule.runOnIdle {
                host.openSettingsTargetKey.value = panelKey
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("settings_prefs_section", useUnmergedTree = true)
                .performScrollToNode(hasTestTag(buttonTag))
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(buttonTag, useUnmergedTree = true)
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
        }

        fun clickDeveloperButton(buttonTag: String) {
            composeRule.onNode(
                hasScrollAction() and hasAnyAncestor(hasTestTag("desktop_settings_subscreen_developer_settings")),
                useUnmergedTree = true,
            ).performScrollToNode(hasTestTag(buttonTag))
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(buttonTag, useUnmergedTree = true)
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
        }

        for (packKey in CHROME_PACK_KEYS) {
            if (activePackKey != packKey) {
                composeRule.runOnIdle {
                    activePackKey = packKey
                }
                composeRule.waitForIdle()
            }

            openSettingsFloater(packKey)

            // Deep linking while on a single-level subscreen must reset to root, display the target section, and clear the key.
            clickSettingsButton(SETTINGS_CONTROLS_PANEL_KEY, "settings_open_controls")
            val _ = composeRule.onNodeWithTag("desktop_settings_subscreen_controls", useUnmergedTree = true).assertIsDisplayed()
            composeRule.runOnIdle {
                host.openSettingsTargetKey.value = SETTINGS_MATURITY_PANEL_KEY
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("settings_screen_root", useUnmergedTree = true).assertIsDisplayed()
            composeRule.onNodeWithTag("desktop_settings_subscreen_header", useUnmergedTree = true).assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_settings_subscreen_controls", useUnmergedTree = true).assertDoesNotExist()
            val _ = composeRule.onNodeWithTag(SETTINGS_MATURITY_PANEL_KEY, useUnmergedTree = true).assertIsDisplayed()
            assertNull(
                "[$packKey] Single-level subscreen deep link must clear host.openSettingsTargetKey after root SettingsScreen consumes it",
                host.openSettingsTargetKey.value,
            )

            // Deep linking from a nested multi-level subscreen (DEVELOPER_SETTINGS -> DEBUG_SETTINGS) must pop the entire stack in one step.
            clickSettingsButton(SETTINGS_DIAGNOSTICS_PANEL_KEY, "settings_open_developer_settings")
            val _ = composeRule.onNodeWithTag("desktop_settings_subscreen_developer_settings", useUnmergedTree = true)
                .assertIsDisplayed()
            clickDeveloperButton("dev_settings_open_debug_settings_button")
            val _ = composeRule.onNodeWithTag("desktop_settings_subscreen_debug_settings", useUnmergedTree = true)
                .assertIsDisplayed()
            composeRule.runOnIdle {
                host.openSettingsTargetKey.value = SETTINGS_MATURITY_PANEL_KEY
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("settings_screen_root", useUnmergedTree = true).assertIsDisplayed()
            composeRule.onNodeWithTag("desktop_settings_subscreen_header", useUnmergedTree = true).assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_settings_subscreen_debug_settings", useUnmergedTree = true).assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_settings_subscreen_developer_settings", useUnmergedTree = true).assertDoesNotExist()
            val _ = composeRule.onNodeWithTag(SETTINGS_MATURITY_PANEL_KEY, useUnmergedTree = true).assertIsDisplayed()
            assertNull(
                "[$packKey] Nested subscreen deep link must clear host.openSettingsTargetKey after root SettingsScreen consumes it",
                host.openSettingsTargetKey.value,
            )

            // Minimizing while on a subscreen preserves it when restored without a deep link, and resets to root when restored with a deep link.
            clickSettingsButton(SETTINGS_DIAGNOSTICS_PANEL_KEY, "settings_open_developer_settings")
            val _ = composeRule.onNodeWithTag("desktop_settings_subscreen_developer_settings", useUnmergedTree = true)
                .assertIsDisplayed()
            composeRule.runOnIdle {
                host.minimiseLayoutPanel("settings")
            }
            composeRule.waitForIdle()
            composeRule.runOnIdle {
                host.unminimiseLayoutPanel("settings")
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_settings_subscreen_developer_settings", useUnmergedTree = true)
                .assertIsDisplayed()

            composeRule.runOnIdle {
                host.minimiseLayoutPanel("settings")
            }
            composeRule.waitForIdle()
            composeRule.runOnIdle {
                host.openSettingsTargetKey.value = SETTINGS_MATURITY_PANEL_KEY
                host.floatLayoutPanel("settings")
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("settings_screen_root", useUnmergedTree = true).assertIsDisplayed()
            composeRule.onNodeWithTag("desktop_settings_subscreen_header", useUnmergedTree = true).assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_settings_subscreen_developer_settings", useUnmergedTree = true).assertDoesNotExist()
            val _ = composeRule.onNodeWithTag(SETTINGS_MATURITY_PANEL_KEY, useUnmergedTree = true).assertIsDisplayed()
            assertNull(
                "[$packKey] Restoring a minimized settings floater with a deep link must clear host.openSettingsTargetKey",
                host.openSettingsTargetKey.value,
            )

            composeRule.runOnIdle {
                host.closeLayoutPanel("settings")
            }
            composeRule.waitForIdle()
        }
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun mapFloaterMaturityRecoveryFloatsSettingsWithMaturityTargetAndClearsMoreRequest() {
        val viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        host.session.cancelTeleportSession()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, "world")
        val stateField = host.session.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        (stateField.get(host.session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED
        val regionField = host.session.javaClass.getDeclaredField("_region").apply { isAccessible = true }
        (regionField.get(host.session) as MutableStateFlow<RegionInfo?>).value = RegionInfo(
            name = "Ahern",
            access = 13,
            handle = MapTiles.regionHandle(1000, 1000),
        )
        val worldField = host.session.javaClass.getDeclaredField("worldState").apply { isAccessible = true }
        val worldState = checkNotNull(worldField.get(host.session))
        val maturityField = worldState.javaClass.getDeclaredField("_accountMaturity").apply { isAccessible = true }
        (maturityField.get(worldState) as MutableStateFlow<AccountMaturityState>).value = AccountMaturityState(
            current = MaturityRating.GENERAL,
            maxAllowed = MaturityRating.ADULT,
            canUpdate = true,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    DesktopFloatersHost(
                        host = host,
                        mountWorldViewport = true,
                        toggleZen = {},
                        worldViewport = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("real_panels_world_viewport"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val mapState = requireNotNull(host.layoutState.value.panels["map"])
        val resolvedMapRect = resolveDesktopFloaterRect(
            panelId = "map",
            panelState = mapState.copy(floatRectDp = null),
            viewport = viewport,
            packKey = "polished",
        )
        composeRule.runOnIdle {
            host.floatLayoutPanel("map", resolvedMapRect)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_floater_map").assertIsDisplayed()

        val attempt = host.session.startTeleportSession("Adult Island", TeleportPresentationMode.BANNER_REMOTE).attemptId
        host.session.failTeleportSession(
            reason = "Region requires Adult maturity",
            reasonCode = TeleportMessages.CODE_MATURITY_RESTRICTED,
            attemptId = attempt,
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("teleport_recovery_maturity_settings", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertNull(
            "Opening maturity settings from map floater must cancel the failed teleport session",
            host.session.teleportSession.value,
        )
        assertFalse(
            "Desktop map maturity recovery must clear host.openSettingsRequested so More modal does not jump to Settings later",
            host.openSettingsRequested.value,
        )
        assertTrue(
            "Desktop map maturity recovery must float the settings panel",
            host.layoutState.value.panels["settings"]?.open == true,
        )
        val _ = composeRule.onNodeWithTag("desktop_floater_settings").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_screen_root", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(SETTINGS_MATURITY_PANEL_KEY, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun desktopMoreModalAndFallbackDestinationSelectionOpenMappedFloaters() {
        var desktopMoreModalOpen by mutableStateOf(true)
        var destination by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    DesktopFloatersHost(
                        host = host,
                        mountWorldViewport = true,
                        toggleZen = {},
                        worldViewport = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("real_panels_world_viewport"))
                        },
                        activeModalTitle = if (desktopMoreModalOpen) "More" else null,
                        onDismissModal = if (desktopMoreModalOpen) {
                            { desktopMoreModalOpen = false }
                        } else {
                            null
                        },
                        modalContent = if (desktopMoreModalOpen) {
                            {
                                MoreScreen(
                                    host = host,
                                    returnDestination = NavDestination.WORLD,
                                    onReturnToDestination = { desktopMoreModalOpen = false },
                                    visibleNavDestinations = listOf(NavDestination.WORLD, NavDestination.MORE),
                                    onSelectNavDestination = { tapped ->
                                        handleDesktopFloatersDestinationSelection(
                                            tapped = tapped,
                                            currentDestination = destination,
                                            isMoreModalOpen = desktopMoreModalOpen,
                                            performUiAudio = {},
                                            performHaptic = {},
                                            onPinWorldDestination = { destination = NavDestination.WORLD },
                                            onOpenFloater = { floaterId ->
                                                openDesktopFloaterInWorkspace(
                                                    floaterId = floaterId,
                                                    host = host,
                                                    onPinWorldDestination = { destination = NavDestination.WORLD },
                                                )
                                            },
                                            onOpenMoreHubModal = { desktopMoreModalOpen = true },
                                            onDismissMoreModal = { desktopMoreModalOpen = false },
                                        )
                                    },
                                )
                            }
                        } else {
                            null
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("more_menu_list", useUnmergedTree = true)
            .performScrollToNode(hasTestTag("more_item_nav_map"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("more_item_nav_map", useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertFalse(
            "Selecting a destination from desktop More modal must dismiss the modal",
            desktopMoreModalOpen,
        )
        assertTrue(
            "Selecting Map from desktop More modal must open the map floater",
            host.layoutState.value.panels["map"]?.open == true,
        )
        val _ = composeRule.onNodeWithTag("desktop_floater_map").assertIsDisplayed()

        // Verify MORE_FALLBACK destination router opens mapped floaters and safely ignores null mappings.
        composeRule.runOnIdle {
            host.closeLayoutPanel("map")
        }
        composeRule.waitForIdle()
        val panelsBeforeNullFallback = host.layoutState.value.panels
        composeRule.runOnIdle {
            openDesktopMoreFallbackDestination(NavDestination.WORLD, host)
            openDesktopMoreFallbackDestination(NavDestination.MORE, host)
        }
        composeRule.waitForIdle()
        assertEquals(
            "WORLD and MORE fallback selections must be safely ignored without changing floater state",
            panelsBeforeNullFallback,
            host.layoutState.value.panels,
        )

        assertFalse(
            "friends floater must start closed before testing MORE_FALLBACK routing",
            host.layoutState.value.panels["friends"]?.open == true,
        )
        composeRule.runOnIdle {
            openDesktopMoreFallbackDestination(NavDestination.FRIENDS, host)
        }
        composeRule.waitForIdle()
        assertTrue(
            "MORE_FALLBACK selection for FRIENDS must open the friends floater",
            host.layoutState.value.panels["friends"]?.open == true,
        )
        val _ = composeRule.onNodeWithTag("desktop_floater_friends").assertIsDisplayed()

        composeRule.runOnIdle {
            host.minimiseLayoutPanel("friends")
        }
        composeRule.waitForIdle()
        assertTrue(host.layoutState.value.panels["friends"]?.minimised == true)

        composeRule.runOnIdle {
            openDesktopMoreFallbackDestination(NavDestination.FRIENDS, host)
        }
        composeRule.waitForIdle()
        assertFalse(
            "MORE_FALLBACK selection for a minimised floater must unminimise it",
            host.layoutState.value.panels["friends"]?.minimised == true,
        )
        val _ = composeRule.onNodeWithTag("desktop_floater_friends").assertIsDisplayed()
    }

    @Test
    fun allEighteenMultiViewFloatersRenderSubViewBarsAndSwitchTabsAcrossChromePacks() {
        val viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        var activePackKey by mutableStateOf(CHROME_PACK_KEYS.first())

        composeRule.setContent {
            key(activePackKey) {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(
                        palette = Palettes.byKey("ink"),
                        layout = LayoutPacks.byKey(activePackKey),
                    ) {
                        DesktopFloatersHost(
                            host = host,
                            mountWorldViewport = true,
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("real_panels_world_viewport"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(18, SUBVIEW_HOSTED_PANEL_SPECS.size)
        for (packKey in CHROME_PACK_KEYS) {
            if (activePackKey != packKey) {
                composeRule.runOnIdle {
                    activePackKey = packKey
                }
                composeRule.waitForIdle()
            }

            for ((panelId, screenKey) in SUBVIEW_HOSTED_PANEL_SPECS) {
                val entries = host.subViews.entriesFor(screenKey)
                assertTrue(
                    "[$packKey/$panelId] Expected at least 2 sub-view entries for $screenKey",
                    entries.size >= 2,
                )
                val firstEntry = entries[0]
                val secondEntry = entries[1]
                val firstTag = subViewTabTestTag(screenKey, firstEntry.id)
                val secondTag = subViewTabTestTag(screenKey, secondEntry.id)

                val panelState = requireNotNull(host.layoutState.value.panels[panelId])
                val resolvedRect = resolveDesktopFloaterRect(
                    panelId = panelId,
                    panelState = panelState.copy(floatRectDp = null),
                    viewport = viewport,
                    packKey = packKey,
                )
                composeRule.runOnIdle {
                    host.subViews.select(screenKey, firstEntry.id)
                    host.floatLayoutPanel(panelId, resolvedRect)
                }
                composeRule.waitForIdle()

                val _ = composeRule.onNodeWithTag("desktop_floater_$panelId").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag(firstTag, useUnmergedTree = true).assertIsDisplayed()
                val secondNode = composeRule.onAllNodesWithTag(secondTag, useUnmergedTree = true).onLast()
                if (composeRule.onAllNodes(hasTestTag(secondTag) and hasAnyAncestor(hasScrollAction()), useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty()
                ) {
                    val _ = secondNode.performScrollTo()
                }
                val _ = secondNode.assertIsDisplayed().performClick()
                composeRule.waitForIdle()

                assertEquals(
                    "[$packKey/$panelId] Clicking $secondTag must update host.subViews for $screenKey",
                    secondEntry.id,
                    host.subViews.activeSubView(screenKey),
                )

                val canClose = LpLayoutModel.def(panelId)?.canClose == true
                composeRule.runOnIdle {
                    host.subViews.select(screenKey, firstEntry.id)
                    if (canClose) {
                        host.closeLayoutPanel(panelId)
                    } else {
                        host.minimiseLayoutPanel(panelId)
                    }
                }
                composeRule.waitForIdle()
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun friendsAndInventoryFloatersDoNotRenderDuplicateSubViewBarsAcrossChromePacks() {
        val viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        val rootFolderId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
        val invField = host.session.javaClass.getDeclaredField("_inventory").apply { isAccessible = true }
        (invField.get(host.session) as MutableStateFlow<InventoryState>).value = InventoryState(
            rootId = rootFolderId,
            folders = mapOf(
                rootFolderId to InventoryFolder(
                    id = rootFolderId,
                    parentId = null,
                    name = "My Inventory",
                    typeDefault = 8,
                    version = 1,
                ),
            ),
            loaded = setOf(rootFolderId),
        )
        var activePackKey by mutableStateOf(CHROME_PACK_KEYS.first())

        composeRule.setContent {
            key(activePackKey) {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(
                        palette = Palettes.byKey("ink"),
                        layout = LayoutPacks.byKey(activePackKey),
                    ) {
                        DesktopFloatersHost(
                            host = host,
                            mountWorldViewport = true,
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("real_panels_world_viewport"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (packKey in CHROME_PACK_KEYS) {
            if (activePackKey != packKey) {
                composeRule.runOnIdle {
                    activePackKey = packKey
                }
                composeRule.waitForIdle()
            }

            // Friends floater mounts PeopleHubScreen with its own hub bar and a single Friends filter strip.
            val friendsRect = resolveDesktopFloaterRect(
                panelId = "friends",
                panelState = requireNotNull(host.layoutState.value.panels["friends"]).copy(floatRectDp = null),
                viewport = viewport,
                packKey = packKey,
            )
            composeRule.runOnIdle {
                host.floatLayoutPanel("friends", friendsRect)
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("desktop_floater_friends").assertIsDisplayed()
            assertEquals(
                "[$packKey] PeopleHubScreen must render exactly one Friends hub tab",
                1,
                composeRule.onAllNodesWithTag("people_hub_tab_friends", useUnmergedTree = true).fetchSemanticsNodes().size,
            )
            assertEquals(
                "[$packKey] Friends floater must not duplicate people_tab_all via generic SubViewBarHost",
                1,
                composeRule.onAllNodesWithTag("people_tab_all", useUnmergedTree = true).fetchSemanticsNodes().size,
            )

            composeRule.runOnIdle {
                host.closeLayoutPanel("friends")
            }
            composeRule.waitForIdle()

            // Inventory floater mounts InventoryScreen with showInlineTabs = true and no duplicate SubViewBarHost bar.
            val inventoryRect = resolveDesktopFloaterRect(
                panelId = "inventory",
                panelState = requireNotNull(host.layoutState.value.panels["inventory"]).copy(floatRectDp = null),
                viewport = viewport,
                packKey = packKey,
            )
            composeRule.runOnIdle {
                host.floatLayoutPanel("inventory", inventoryRect)
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("desktop_floater_inventory").assertIsDisplayed()
            assertEquals(
                "[$packKey] Inventory floater must render exactly one inline tab strip",
                1,
                composeRule.onAllNodesWithTag("inventory_inline_tabs", useUnmergedTree = true).fetchSemanticsNodes().size,
            )
            assertEquals(
                "[$packKey] Inventory floater must not mount a duplicate SubViewBarHost inventory_tab_all",
                0,
                composeRule.onAllNodesWithTag("inventory_tab_all", useUnmergedTree = true).fetchSemanticsNodes().size,
            )

            composeRule.runOnIdle {
                host.closeLayoutPanel("inventory")
            }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun narrowHighTabCountFloatersScrollAndActivateTabsWithoutClipping() {
        var activePackKey by mutableStateOf(CHROME_PACK_KEYS.first())

        composeRule.setContent {
            key(activePackKey) {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(
                        palette = Palettes.byKey("ink"),
                        layout = LayoutPacks.byKey(activePackKey),
                    ) {
                        DesktopFloatersHost(
                            host = host,
                            mountWorldViewport = true,
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("real_panels_world_viewport"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val narrowCases = listOf(
            "parcel" to ScreenSubViewRegistry.SCREEN_PARCEL,
            "search" to ScreenSubViewRegistry.SCREEN_SEARCH,
            "outfits" to ScreenSubViewRegistry.SCREEN_OUTFITS,
            "offline_grid" to ScreenSubViewRegistry.SCREEN_OFFLINE_GRID,
        )
        val narrowRect = LpRect(xDp = 40, yDp = 40, widthDp = 240, heightDp = 360)

        for (packKey in CHROME_PACK_KEYS) {
            if (activePackKey != packKey) {
                composeRule.runOnIdle {
                    activePackKey = packKey
                }
                composeRule.waitForIdle()
            }

            for ((panelId, screenKey) in narrowCases) {
                val entries = host.subViews.entriesFor(screenKey)
                val firstEntry = entries.first()
                val lastEntry = entries.last()
                val firstTag = subViewTabTestTag(screenKey, firstEntry.id)
                val lastTag = subViewTabTestTag(screenKey, lastEntry.id)

                composeRule.runOnIdle {
                    host.subViews.select(screenKey, firstEntry.id)
                    host.floatLayoutPanel(panelId, narrowRect)
                }
                composeRule.waitForIdle()

                val _ = composeRule.onNodeWithTag("desktop_floater_$panelId").assertIsDisplayed()
                val firstBounds = composeRule.onNodeWithTag(firstTag, useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "[$packKey/$panelId] First tab $firstTag must have positive unclipped width",
                    firstBounds.width.value > 0f,
                )
                assertTrue(
                    "[$packKey/$panelId] First tab $firstTag must have positive unclipped height",
                    firstBounds.height.value > 0f,
                )

                val lastNode = composeRule.onAllNodesWithTag(lastTag, useUnmergedTree = true).onLast()
                if (composeRule.onAllNodes(hasTestTag(lastTag) and hasAnyAncestor(hasScrollAction()), useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty()
                ) {
                    val _ = lastNode.performScrollTo()
                }
                val _ = lastNode.assertIsDisplayed()
                val lastBounds = lastNode.getUnclippedBoundsInRoot()
                assertTrue(
                    "[$packKey/$panelId] Last tab $lastTag must have positive unclipped width after scroll",
                    lastBounds.width.value > 0f,
                )
                assertTrue(
                    "[$packKey/$panelId] Last tab $lastTag must have positive unclipped height after scroll",
                    lastBounds.height.value > 0f,
                )
                val _ = lastNode.performClick()
                composeRule.waitForIdle()

                assertEquals(
                    "[$packKey/$panelId] Clicking scrolled last tab $lastTag in narrow floater must select ${lastEntry.id}",
                    lastEntry.id,
                    host.subViews.activeSubView(screenKey),
                )

                composeRule.runOnIdle {
                    host.subViews.select(screenKey, firstEntry.id)
                    host.closeLayoutPanel(panelId)
                }
                composeRule.waitForIdle()
            }
        }
    }

    @Test
    fun narrowChatFloaterCollapsesUtilitiesAndRestoresOnLiveResizeAcrossChromePacks() {
        var activePackKey by mutableStateOf(CHROME_PACK_KEYS.first())

        composeRule.setContent {
            key(activePackKey) {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(
                        palette = Palettes.byKey("ink"),
                        layout = LayoutPacks.byKey(activePackKey),
                    ) {
                        DesktopFloatersHost(
                            host = host,
                            mountWorldViewport = true,
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("real_panels_world_viewport"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (packKey in CHROME_PACK_KEYS) {
            composeRule.runOnIdle {
                activePackKey = packKey
                host.chatNavigationState.clearAll()
                host.imTarget.value = null
                host.conferenceTarget.value = null
                host.groupTarget.value = null
                host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")
            }
            composeRule.waitForIdle()

            // Narrow widths (240dp and 360dp) collapse presence and search into chat_chrome_more_button.
            for (narrowWidthDp in listOf(240, 360)) {
                composeRule.runOnIdle {
                    host.floatLayoutPanel(
                        panelId = "chat",
                        rect = LpRect(xDp = 40, yDp = 40, widthDp = narrowWidthDp, heightDp = 360),
                    )
                }
                composeRule.waitForIdle()

                val _ = composeRule.onNodeWithTag("desktop_floater_chat").assertIsDisplayed()
                composeRule.onNodeWithTag("presence_status_chip").assertDoesNotExist()
                composeRule.onNodeWithTag("local_chat_search_button").assertDoesNotExist()

                val moreBtn = composeRule.onNodeWithTag("chat_chrome_more_button")
                val _ = moreBtn.assertIsDisplayed()
                val _ = moreBtn.assertWidthIsAtLeast(48.dp)
                val _ = moreBtn.assertHeightIsAtLeast(48.dp)
                val _ = moreBtn.performClick()
                composeRule.waitForIdle()

                val _ = composeRule.onNodeWithTag("chat_chrome_presence_action").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("local_chat_search_button").assertIsDisplayed()

                // Dismiss overflow menu by clicking local_chat_search_button, then reset search state.
                val _ = composeRule.onNodeWithTag("local_chat_search_button").performClick()
                composeRule.waitForIdle()
                composeRule.runOnIdle {
                    host.chatNavigationState.clearAll()
                }
                composeRule.waitForIdle()
            }

            // Live transient resize (persist = false) to 480dp restores inline presence and search
            // without closing or reopening the Chat floater.
            composeRule.runOnIdle {
                host.floatLayoutPanel(
                    panelId = "chat",
                    rect = LpRect(xDp = 40, yDp = 40, widthDp = 480, heightDp = 360),
                    persist = false,
                )
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("presence_status_chip").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("local_chat_search_button").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("chat_chrome_more_button").assertIsDisplayed()

            // Live transient resize back below 440dp collapses them again immediately.
            composeRule.runOnIdle {
                host.floatLayoutPanel(
                    panelId = "chat",
                    rect = LpRect(xDp = 40, yDp = 40, widthDp = 360, heightDp = 360),
                    persist = false,
                )
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("presence_status_chip").assertDoesNotExist()
            composeRule.onNodeWithTag("local_chat_search_button").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("chat_chrome_more_button").assertIsDisplayed()

            // At 440dp outer width, LCARS (elbow bar) and Win95 (sharp bevel inset) subtract chrome
            // width so inner body width drops below 440dp and stays collapsed, while polished
            // (0 inset, 0 elbow bar) has 440dp inner width and shows inline controls.
            composeRule.runOnIdle {
                host.floatLayoutPanel(
                    panelId = "chat",
                    rect = LpRect(xDp = 40, yDp = 40, widthDp = 440, heightDp = 360),
                )
            }
            composeRule.waitForIdle()

            if (packKey == "polished") {
                val _ = composeRule.onNodeWithTag("presence_status_chip").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("local_chat_search_button").assertIsDisplayed()
            } else {
                composeRule.onNodeWithTag("presence_status_chip").assertDoesNotExist()
                composeRule.onNodeWithTag("local_chat_search_button").assertDoesNotExist()
            }

            composeRule.runOnIdle {
                host.closeLayoutPanel("chat")
            }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun narrowLowTabCountFloatersReceiveInnerBodyWidthOnFirstCompositionAcrossChromePacks() {
        var activePackKey by mutableStateOf(CHROME_PACK_KEYS.first())
        val firstPassProvidedWidths = mutableMapOf<String, Dp?>()
        val expectedBodyWidths = mutableMapOf<String, Dp>()

        composeRule.setContent {
            key(activePackKey) {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(
                        palette = Palettes.byKey("ink"),
                        layout = LayoutPacks.byKey(activePackKey),
                    ) {
                        val look = LocalLinkpointLook.current
                        val layout = LayoutPacks.byKey(activePackKey)
                        val chrome = look.resolveFloaterChrome(isActive = true, isShaded = false)
                        val isSharpBevel = LookResolver.isSharpBevel(layout) || chrome.isBevelFrame
                        val sharpBevelInset = resolveFloaterSharpBevelFrameInset(
                            look = look,
                            layout = layout,
                            isSharpBevel = isSharpBevel,
                        )
                        val elbowBarWidth = if (chrome.showElbowBar) {
                            (chrome.elbowWidth / 4f).coerceAtLeast(look.lcars.headerHorizontalPadding)
                        } else {
                            0.dp
                        }
                        expectedBodyWidths[activePackKey] = (240.dp - sharpBevelInset * 2 - elbowBarWidth)
                            .coerceAtLeast(0.dp)

                        DesktopFloatersHost(
                            host = host,
                            mountWorldViewport = true,
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("real_panels_world_viewport"))
                            },
                            panelContentOverride = { panelId ->
                                val key = "$activePackKey/$panelId"
                                if (key !in firstPassProvidedWidths) {
                                    firstPassProvidedWidths[key] = LocalCompactNavBarAvailableWidth.current
                                }
                                DesktopFloaterPanelContent(
                                    host = host,
                                    panelId = panelId,
                                )
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val lowTabCountCases = listOf(
            "chat" to ScreenSubViewRegistry.SCREEN_CHAT,
            "radar" to ScreenSubViewRegistry.SCREEN_RADAR,
            "groups" to ScreenSubViewRegistry.SCREEN_GROUPS,
            "settings" to ScreenSubViewRegistry.SCREEN_SETTINGS,
        )
        val narrowRect = LpRect(xDp = 40, yDp = 40, widthDp = 240, heightDp = 360)

        for (packKey in CHROME_PACK_KEYS) {
            if (activePackKey != packKey) {
                composeRule.runOnIdle {
                    activePackKey = packKey
                }
                composeRule.waitForIdle()
            }

            for ((panelId, screenKey) in lowTabCountCases) {
                val entries = host.subViews.entriesFor(screenKey)
                assertTrue(
                    "[$packKey/$panelId] Expected <= 3 sub-view tabs for low-tab-count regression case",
                    entries.size <= 3,
                )
                val firstEntry = entries.first()
                val lastEntry = entries.last()
                val firstTag = subViewTabTestTag(screenKey, firstEntry.id)
                val lastTag = subViewTabTestTag(screenKey, lastEntry.id)

                composeRule.runOnIdle {
                    host.subViews.select(screenKey, firstEntry.id)
                    host.floatLayoutPanel(panelId, narrowRect)
                }
                composeRule.waitForIdle()

                val expectedWidth = expectedBodyWidths.getValue(packKey)
                assertEquals(
                    "[$packKey/$panelId] FloaterWindowFrame must provide inner body width on first composition pass",
                    expectedWidth,
                    firstPassProvidedWidths["$packKey/$panelId"],
                )

                val _ = composeRule.onNodeWithTag("desktop_floater_$panelId").assertIsDisplayed()
                val firstBounds = composeRule.onNodeWithTag(firstTag, useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "[$packKey/$panelId] First tab $firstTag must have positive unclipped width",
                    firstBounds.width.value > 0f,
                )
                assertTrue(
                    "[$packKey/$panelId] First tab $firstTag must have positive unclipped height",
                    firstBounds.height.value > 0f,
                )

                val lastNode = composeRule.onAllNodesWithTag(lastTag, useUnmergedTree = true).onLast()
                if (composeRule.onAllNodes(hasTestTag(lastTag) and hasAnyAncestor(hasScrollAction()), useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty()
                ) {
                    val _ = lastNode.performScrollTo()
                }
                val _ = lastNode.assertIsDisplayed()
                val lastBounds = lastNode.getUnclippedBoundsInRoot()
                assertTrue(
                    "[$packKey/$panelId] Last tab $lastTag must have positive unclipped width",
                    lastBounds.width.value > 0f,
                )
                assertTrue(
                    "[$packKey/$panelId] Last tab $lastTag must have positive unclipped height",
                    lastBounds.height.value > 0f,
                )
                val _ = lastNode.performClick()
                composeRule.waitForIdle()

                assertEquals(
                    "[$packKey/$panelId] Clicking last tab $lastTag in narrow floater must select ${lastEntry.id}",
                    lastEntry.id,
                    host.subViews.activeSubView(screenKey),
                )

                composeRule.runOnIdle {
                    host.subViews.select(screenKey, firstEntry.id)
                    host.closeLayoutPanel(panelId)
                }
                composeRule.waitForIdle()
            }
        }
    }

    private fun subViewTabTestTag(screenKey: String, entryId: String): String = when (screenKey) {
        ScreenSubViewRegistry.SCREEN_CHAT -> when (entryId) {
            "local" -> "chat_tab_local"
            "im" -> "chat_tab_messages"
            else -> "chat_tab_groups"
        }

        ScreenSubViewRegistry.SCREEN_RADAR -> "radar_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_MAP -> "map_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_MUTE_LIST -> "blocked_filter_$entryId"

        ScreenSubViewRegistry.SCREEN_PARCEL -> "parcel_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_SEARCH -> "grid_search_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_PROFILE -> "profile_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_OUTFITS -> when (entryId) {
            "outfits" -> "outfits_tab_outfits"
            "saved" -> "outfits_tab_saved"
            "starters" -> "outfits_tab_starters"
            else -> "outfits_tab_appearance"
        }

        else -> "subview_tab_${screenKey.lowercase()}_$entryId"
    }

    private fun countDescendants(node: SemanticsNode): Int {
        var count = 0
        for (child in node.children) {
            count += 1 + countDescendants(child)
        }
        return count
    }

    private fun hasVisibleRealContent(node: SemanticsNode): Boolean {
        for (child in node.children) {
            val hasText = child.config.getOrNull(SemanticsProperties.Text)
                ?.any { it.text.isNotBlank() } == true
            val hasEditableText = child.config.getOrNull(SemanticsProperties.EditableText)
                ?.text?.isNotBlank() == true
            val hasContentDescription = child.config.getOrNull(SemanticsProperties.ContentDescription)
                ?.any { it.isNotBlank() } == true
            val hasTag = child.config.getOrNull(SemanticsProperties.TestTag)
                ?.isNotBlank() == true
            val bounds = child.boundsInRoot
            val hasPositiveBounds = bounds.width > 0f && bounds.height > 0f
            if (hasPositiveBounds && (hasText || hasEditableText || hasContentDescription || hasTag)) {
                return true
            }
            if (hasVisibleRealContent(child)) {
                return true
            }
        }
        return false
    }

    @Test
    fun sixEmbeddedToolPanelFloatersSuppressDuplicateHeadersAndPreserveSubtitlesAndBadges() {
        val viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        val regionField = host.session.javaClass.getDeclaredField("_region").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (regionField.get(host.session) as MutableStateFlow<RegionInfo?>).value = RegionInfo(
            name = "Ahern",
            access = 13,
            handle = MapTiles.regionHandle(1000, 1000),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    DesktopFloatersHost(
                        host = host,
                        mountWorldViewport = true,
                        toggleZen = {},
                        worldViewport = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("embedded_floater_world_viewport"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val embeddedPanelIds = listOf(
            "objects",
            "voice",
            "parcel",
            "search",
            "transactions",
            "grid_console",
        )

        for (panelId in embeddedPanelIds) {
            val panelState = requireNotNull(host.layoutState.value.panels[panelId])
            val resolved = resolveDesktopFloaterRect(
                panelId = panelId,
                panelState = panelState.copy(floatRectDp = null),
                viewport = viewport,
                packKey = "polished",
            )
            composeRule.runOnIdle {
                host.floatLayoutPanel(panelId, resolved)
            }
            composeRule.waitForIdle()

            // Outer FloaterWindowFrame titlebar is shown, while duplicate inner PanelChromeHeader is suppressed.
            val _ = composeRule.onNodeWithTag("floater_body_$panelId", useUnmergedTree = true).assertIsDisplayed()
            val duplicateHeadersInBody = composeRule.onAllNodes(
                hasTestTag("tool_panel_chrome_header") and hasAnyAncestor(hasTestTag("floater_body_$panelId")),
                useUnmergedTree = true,
            ).fetchSemanticsNodes()
            assertTrue(
                "[$panelId] Expected duplicate inner PanelChromeHeader to be suppressed inside floater_body_$panelId",
                duplicateHeadersInBody.isEmpty(),
            )

            // Compact inline status row preserves live status subtitles inside the floater body.
            val _ = composeRule.onNode(
                hasTestTag("tool_panel_embedded_status_row") and hasAnyAncestor(hasTestTag("floater_body_$panelId")),
                useUnmergedTree = true,
            ).assertIsDisplayed()

            if (panelId == "parcel") {
                val _ = composeRule.onNode(
                    hasTestTag("parcel_maturity_badge") and hasAnyAncestor(hasTestTag("floater_body_parcel")),
                    useUnmergedTree = true,
                ).assertIsDisplayed()
            }

            composeRule.runOnIdle {
                host.closeLayoutPanel(panelId)
            }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun offlineGridFloaterPreservesFramedInnerThemedToolPanelCards() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    DesktopFloatersHost(
                        host = host,
                        mountWorldViewport = true,
                        toggleZen = {},
                        worldViewport = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("offline_grid_world_viewport"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val panelState = requireNotNull(host.layoutState.value.panels["offline_grid"])
        val resolved = resolveDesktopFloaterRect(
            panelId = "offline_grid",
            panelState = panelState.copy(floatRectDp = null),
            viewport = viewport,
            packKey = "polished",
        )
        composeRule.runOnIdle {
            host.floatLayoutPanel("offline_grid", resolved)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("floater_body_offline_grid", useUnmergedTree = true).assertIsDisplayed()
        // Inner ThemedToolPanel cards in OfflineGridScreen do not opt into embeddedInFloater and keep their headers.
        val assetsCardTitle = app.getString(R.string.dest_offline_grid_assets_title)
        val innerEmbeddedStatusRows = composeRule.onAllNodes(
            hasTestTag("tool_panel_embedded_status_row") and hasAnyAncestor(hasTestTag("floater_body_offline_grid")),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertTrue(
            "Expected OfflineGridScreen inner ThemedToolPanel cards not to enter embeddedInFloater mode",
            innerEmbeddedStatusRows.isEmpty(),
        )
        val listNode = composeRule.onNode(
            hasScrollAction() and hasAnyAncestor(hasTestTag("floater_body_offline_grid")),
            useUnmergedTree = true,
        )
        val _ = listNode.performScrollToNode(hasText(assetsCardTitle, ignoreCase = true))
        val innerCardHeaders = composeRule.onAllNodes(
            hasTestTag("tool_panel_chrome_header") and hasAnyAncestor(hasTestTag("floater_body_offline_grid")),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertTrue(
            "Expected OfflineGridScreen inner ThemedToolPanel cards to retain PanelChromeHeader",
            innerCardHeaders.isNotEmpty(),
        )
        val _ = composeRule.onNode(
            hasText(assetsCardTitle, ignoreCase = true) and hasAnyAncestor(hasTestTag("floater_body_offline_grid")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
    }

    @Test
    fun soundScreenInsideSettingsFloaterPreservesVoicePanelChromeHeader() {
        val viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    DesktopFloatersHost(
                        host = host,
                        mountWorldViewport = true,
                        toggleZen = {},
                        worldViewport = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("settings_sound_world_viewport"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val panelState = requireNotNull(host.layoutState.value.panels["settings"])
        val resolved = resolveDesktopFloaterRect(
            panelId = "settings",
            panelState = panelState.copy(floatRectDp = null),
            viewport = viewport,
            packKey = "polished",
        )
        composeRule.runOnIdle {
            host.floatLayoutPanel("settings", resolved)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("floater_body_settings", useUnmergedTree = true).assertIsDisplayed()
        if (composeRule.onAllNodesWithTag("settings_audio_voice_open_mixer_button", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) {
            val _ = composeRule.onNodeWithTag("settings_prefs_section", useUnmergedTree = true)
                .performScrollToNode(hasTestTag("settings_panel_toggle_$SETTINGS_AUDIO_VOICE_PANEL_KEY"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("settings_panel_toggle_$SETTINGS_AUDIO_VOICE_PANEL_KEY", useUnmergedTree = true)
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
        }
        val _ = composeRule.onNodeWithTag("settings_prefs_section", useUnmergedTree = true)
            .performScrollToNode(hasTestTag("settings_audio_voice_open_mixer_button"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_audio_voice_open_mixer_button", useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_settings_subscreen_sound", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNode(
            hasTestTag("voice_controls_sheet") and hasAnyAncestor(hasTestTag("floater_body_settings")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        val _ = composeRule.onNode(
            hasTestTag("tool_panel_chrome_header") and hasAnyAncestor(hasTestTag("voice_controls_sheet")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        val embeddedStatusRows = composeRule.onAllNodes(
            hasTestTag("tool_panel_embedded_status_row") and hasAnyAncestor(hasTestTag("floater_body_settings")),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertTrue(
            "Expected SoundScreen inside settings floater not to render tool_panel_embedded_status_row",
            embeddedStatusRows.isEmpty(),
        )
    }

    @Test
    fun chatVoiceControlsSheetInsideChatFloaterPreservesHeaderAndCloseAction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        val voiceStateField = VoiceController::class.java.getDeclaredField("_state").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val voiceStateFlow = voiceStateField.get(host.session.voice) as MutableStateFlow<VoiceSessionState>
        val previousVoiceState = voiceStateFlow.value
        voiceStateFlow.value = VoiceSessionState.CONNECTED

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(
                        palette = Palettes.byKey("ink"),
                        layout = LayoutPacks.byKey("polished"),
                    ) {
                        DesktopFloatersHost(
                            host = host,
                            mountWorldViewport = true,
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("chat_voice_sheet_world_viewport"))
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val panelState = requireNotNull(host.layoutState.value.panels["chat"])
            val resolved = resolveDesktopFloaterRect(
                panelId = "chat",
                panelState = panelState.copy(floatRectDp = null),
                viewport = viewport,
                packKey = "polished",
            )
            composeRule.runOnIdle {
                host.floatLayoutPanel("chat", resolved)
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("floater_body_chat", useUnmergedTree = true).assertIsDisplayed()
            val _ = composeRule.onNode(
                hasTestTag("chat_voice_channel_button") and hasAnyAncestor(hasTestTag("floater_body_chat")),
                useUnmergedTree = true,
            ).assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("chat_voice_controls_sheet", useUnmergedTree = true).assertIsDisplayed()
            val _ = composeRule.onNode(
                hasTestTag("tool_panel_chrome_header") and hasAnyAncestor(hasTestTag("chat_voice_controls_sheet")),
                useUnmergedTree = true,
            ).assertIsDisplayed()
            val embeddedStatusRows = composeRule.onAllNodes(
                hasTestTag("tool_panel_embedded_status_row") and hasAnyAncestor(hasTestTag("chat_voice_controls_sheet")),
                useUnmergedTree = true,
            ).fetchSemanticsNodes()
            assertTrue(
                "Expected chat_voice_controls_sheet not to render tool_panel_embedded_status_row",
                embeddedStatusRows.isEmpty(),
            )

            val closeContentDescription = app.getString(
                R.string.shell_chrome_close_named_cd,
                app.getString(R.string.social_voice_title),
            )
            val _ = composeRule.onNode(
                hasContentDescription(closeContentDescription) and hasAnyAncestor(hasTestTag("chat_voice_controls_sheet")),
                useUnmergedTree = true,
            ).assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("chat_voice_controls_sheet", useUnmergedTree = true).assertDoesNotExist()
        } finally {
            voiceStateFlow.value = previousVoiceState
        }
    }

    @Test
    fun pipBoyInventoryFloaterDocksInlineThumbTabsAtTopAboveCommandBar() {
        val viewport = LpViewport(DESKTOP_WIDTH_DP, DESKTOP_HEIGHT_DP)
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000201")
        val folderId = UUID.fromString("00000000-0000-4000-8000-000000000202")
        val inventoryState = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                folderId to InventoryFolder(folderId, rootId, "Gear Locker", -1, 1),
            ),
            items = linkedMapOf(),
            loaded = setOf(rootId, folderId),
        )
        val inventoryField = host.session.javaClass.getDeclaredField("_inventory").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val inventoryFlow = inventoryField.get(host.session) as MutableStateFlow<InventoryState>
        inventoryFlow.value = inventoryState
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    DesktopFloatersHost(
                        host = host,
                        mountWorldViewport = true,
                        toggleZen = {},
                        worldViewport = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("pipboy_inventory_floater_world_viewport"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val panelState = requireNotNull(host.layoutState.value.panels["inventory"])
        val resolved = resolveDesktopFloaterRect(
            panelId = "inventory",
            panelState = panelState.copy(floatRectDp = null),
            viewport = viewport,
            packKey = LayoutPacks.PIP_BOY.key,
        )
        composeRule.runOnIdle {
            host.floatLayoutPanel("inventory", resolved)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_floater_inventory").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_body_inventory", useUnmergedTree = true).assertIsDisplayed()

        val thumbTabsMatcher = hasTestTag("inventory_pipboy_thumb_tabs") and
            hasAnyAncestor(hasTestTag("floater_body_inventory"))
        val thumbTabNodes = composeRule.onAllNodes(thumbTabsMatcher, useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertEquals(
            "Expected exactly one PipBoyInventoryThumbTabs strip inside floating inventory window",
            1,
            thumbTabNodes.size,
        )

        val tabsBounds = composeRule.onNode(thumbTabsMatcher, useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val commandBarBounds = composeRule.onNode(
            hasTestTag("inventory_pipboy_command_bar") and hasAnyAncestor(hasTestTag("floater_body_inventory")),
            useUnmergedTree = true,
        ).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Pip-Boy floater thumb tabs (${tabsBounds.bottom}) to dock at top above command bar (${commandBarBounds.top})",
            tabsBounds.bottom <= commandBarBounds.top + 1.dp,
        )
    }

    private companion object {
        const val DESKTOP_WIDTH_DP = 1440
        const val DESKTOP_HEIGHT_DP = 900

        val REAL_PANEL_IDS: List<String> = listOf(
            "chat",
            "friends",
            "groups",
            "notices",
            "radar",
            "map",
            "teleport",
            "inventory",
            "outfits",
            "profile",
            "objects",
            "parcel",
            "search",
            "transactions",
            "mute_list",
            "settings",
            "cache",
            "diagnostics",
            "offline_grid",
            "grid_console",
            "voice",
        )

        val SUBVIEW_HOSTED_PANEL_SPECS: List<Pair<String, String>> = listOf(
            "chat" to ScreenSubViewRegistry.SCREEN_CHAT,
            "groups" to ScreenSubViewRegistry.SCREEN_GROUPS,
            "notices" to ScreenSubViewRegistry.SCREEN_NOTICES,
            "radar" to ScreenSubViewRegistry.SCREEN_RADAR,
            "map" to ScreenSubViewRegistry.SCREEN_MAP,
            "teleport" to ScreenSubViewRegistry.SCREEN_TELEPORT,
            "parcel" to ScreenSubViewRegistry.SCREEN_PARCEL,
            "outfits" to ScreenSubViewRegistry.SCREEN_OUTFITS,
            "profile" to ScreenSubViewRegistry.SCREEN_PROFILE,
            "objects" to ScreenSubViewRegistry.SCREEN_OBJECTS,
            "search" to ScreenSubViewRegistry.SCREEN_SEARCH,
            "transactions" to ScreenSubViewRegistry.SCREEN_TRANSACTIONS,
            "mute_list" to ScreenSubViewRegistry.SCREEN_MUTE_LIST,
            "settings" to ScreenSubViewRegistry.SCREEN_SETTINGS,
            "cache" to ScreenSubViewRegistry.SCREEN_CACHE,
            "diagnostics" to ScreenSubViewRegistry.SCREEN_DIAGNOSTICS,
            "offline_grid" to ScreenSubViewRegistry.SCREEN_OFFLINE_GRID,
            "grid_console" to ScreenSubViewRegistry.SCREEN_GRID_CONSOLE,
        )

        val CHROME_PACK_KEYS: List<String> = listOf(
            "polished",
            "lcars",
            "win95",
        )
    }
}
