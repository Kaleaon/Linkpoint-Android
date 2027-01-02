package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
class AttachmentSitGuardsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun attachHit(app: TestLinkpointApp): Pair<SimObject, PickHit> {
        val scene = app.host.session.scene
        scene.clear()
        val avatar = SimObject(
            localId = 1L,
            fullId = UUID(0xA100, 1L),
            pcode = PCode.AVATAR,
        )
        val attachment = SimObject(
            localId = 801L,
            fullId = UUID(0xA100, 801L),
            parentId = avatar.localId,
            attachmentPoint = 6,
            position = Vec3(0.1f, 0.2f, 0.3f),
        )
        scene.putForTest(avatar)
        scene.putForTest(attachment)
        val hit = PickHit(
            obj = attachment,
            distance = 1.5f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = attachment.fullId,
        )
        return attachment to hit
    }

    @Test
    fun worldActionSheetHidesSitChipForWornAttachment() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (_, hit) = attachHit(app)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = app.host,
                    hit = hit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_action_sit").assertDoesNotExist()
    }

    @Test
    fun objectDetailsDialogHidesSitButtonForWornAttachment() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (_, hit) = attachHit(app)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectDetailsDialog(
                    host = app.host,
                    hit = hit,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("object_dialog_sit").assertDoesNotExist()
    }

    @Test
    fun worldRadialPieMenuDisablesSitSliceWithUnavailableStateForWornAttachment() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (_, hit) = attachHit(app)
        val expectedUnavailable = app.getString(FeatureWorldToolsR.string.world_radial_pie_state_unavailable)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldRadialPieMenu(
                    host = app.host,
                    hit = hit,
                    onDismiss = {},
                    onOpenMoreActions = {},
                    onOpenProfile = { _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_radial_slice_sit")
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expectedUnavailable))
    }

    @Test
    fun areaSearchPanelHidesSitChipForWornAttachment() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (attachment, _) = attachHit(app)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OBJECTS, "nearby")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AreaSearchPanel(host = app.host)
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("area_search_results_list")
            .performScrollToNode(hasTestTag("area_search_filter_row"))
        val _ = composeRule.onNodeWithTag("area_search_filter_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("area_filter_attachments").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("area_filter_apply").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("area_search_touch_${attachment.localId}").fetchSemanticsNode()
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag("area_search_sit_${attachment.localId}").assertDoesNotExist()
    }

    @Test
    fun nonWorldDetailInspectorHidesSitButtonForWornAttachment() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (attachment, _) = attachHit(app)
        val selectionState = NonWorldSplitSelectionState()
        val snackbarHostState = SnackbarHostState()
        selectionState.selectObject(
            AreaSearchItem(
                localId = attachment.localId,
                fullId = attachment.fullId,
                name = "Worn Wristwatch",
                hoverText = null,
                ownerName = "Wearer Resident",
                isAvatar = false,
                isAttachment = true,
                isScripted = true,
                isLight = false,
                worldPos = Vec3(128f, 128f, 25f),
                distanceMeters = 1.0f,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    Box(Modifier.fillMaxSize()) {
                        NonWorldSplitHost(
                            host = app.host,
                            destination = NavDestination.OBJECTS,
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            posture = WindowPostureState.FLAT,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = 1024f,
                            containerHeightPx = 768f,
                            paneMode = PersistentSidePaneMode.BOTH,
                            onCyclePaneMode = {},
                            onSelectPaneMode = {},
                            sidePaneVisible = true,
                            selectionState = selectionState,
                        ) {
                            Text("Objects Primary")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("detail_object_action_sit").assertDoesNotExist()
    }
}
