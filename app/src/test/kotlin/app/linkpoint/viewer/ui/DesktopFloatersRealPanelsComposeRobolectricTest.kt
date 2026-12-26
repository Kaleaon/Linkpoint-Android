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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.TimeZone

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

        val CHROME_PACK_KEYS: List<String> = listOf(
            "polished",
            "lcars",
            "win95",
        )
    }
}
