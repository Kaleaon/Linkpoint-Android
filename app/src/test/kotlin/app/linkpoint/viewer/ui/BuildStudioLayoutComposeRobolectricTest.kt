package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying Build Studio's pinned tab-and-undo bar,
 * independent body scrolling with scroll reset on tab switch, LCARS tab visibility,
 * single-tab undo/redo mounting, uncrowded header width at 336dp/340dp, and collapse behavior.
 */
@RunWith(RobolectricTestRunner::class)
class BuildStudioLayoutComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun setConnectionState(session: ViewerSession, state: ConnectionState) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        val stateFlow = stateField.get(session) as MutableStateFlow<ConnectionState>
        stateFlow.value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setObjectProperties(session: ViewerSession, props: Map<UUID, ObjectInspectInfo>) {
        val field = ViewerSession::class.java.getDeclaredField("_objectProperties")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Map<UUID, ObjectInspectInfo>>).value = props
    }

    private fun prim(
        localId: Long,
        position: Vec3 = Vec3(128.4f, 64.2f, 22.8f),
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        parentId = 0L,
        position = position,
        scale = Vec3(1f, 1f, 1f),
        rotation = Quat.IDENTITY,
        textures = TextureEntry(
            FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            emptyMap(),
        ),
    )

    @Test
    fun tabsAndUndoRedoStayPinnedDuringBodyScrollAndResetScrollOnTabSwitch() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            setConnectionState(app.host.session, ConnectionState.CONNECTED)
            val obj = prim(localId = 801L)
            app.host.session.scene.putForTest(obj)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(340.dp).height(460.dp)) {
                        BuildStudioSheet(
                            host = app.host,
                            selectedObject = obj,
                            initialTab = BuildStudioTab.OBJECT,
                            onClose = {},
                        )
                    }
                }
            }

            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("build_studio_tab_body").assertIsDisplayed()
            val initialTabBarBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val initialUndoBounds = composeRule.onNodeWithTag("build_studio_undo_button")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val initialRedoBounds = composeRule.onNodeWithTag("build_studio_redo_button")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val initialMultiSelectTop = composeRule.onNodeWithTag("build_multiselect_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .top

            // Scroll deep into the Object tab body to reach flags at the bottom.
            val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.OBJECT_METADATA))
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("build_flag_physical").performScrollTo()
            composeRule.waitForIdle()

            val scrolledMultiSelectTop = composeRule.onNodeWithTag("build_multiselect_bar")
                .getUnclippedBoundsInRoot()
                .top
            assertTrue(
                "Body should have scrolled vertically (initial top=$initialMultiSelectTop, scrolled top=$scrolledMultiSelectTop)",
                scrolledMultiSelectTop < initialMultiSelectTop - 20.dp,
            )

            // Tab bar and undo/redo controls must remain pinned at their original top position.
            val scrolledTabBarBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val scrolledUndoBounds = composeRule.onNodeWithTag("build_studio_undo_button")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val scrolledRedoBounds = composeRule.onNodeWithTag("build_studio_redo_button")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertEquals(initialTabBarBounds.top.value, scrolledTabBarBounds.top.value, 1f)
            assertEquals(initialUndoBounds.top.value, scrolledUndoBounds.top.value, 1f)
            assertEquals(initialRedoBounds.top.value, scrolledRedoBounds.top.value, 1f)

            // Switching tabs must reset the body scroll position back to the top.
            val _ = composeRule.onNodeWithTag("build_tab_shape").performScrollTo().performClick()
            composeRule.waitForIdle()

            val resetMultiSelectTop = composeRule.onNodeWithTag("build_multiselect_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .top
            assertEquals(
                "Switching tabs should reset tabScrollState to 0",
                initialMultiSelectTop.value,
                resetMultiSelectTop.value,
                2f,
            )
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun tabsRemainVisibleAndInteractiveUnderLcarsSplitFrame() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            setConnectionState(app.host.session, ConnectionState.CONNECTED)
            val obj = prim(localId = 802L)
            app.host.session.scene.putForTest(obj)
            val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
            var lastSelectedTab: BuildStudioTab? = null

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
                    Box(modifier = Modifier.width(340.dp).height(640.dp)) {
                        BuildStudioSheet(
                            host = app.host,
                            selectedObject = obj,
                            initialTab = BuildStudioTab.OBJECT,
                            onSelectTab = { lastSelectedTab = it },
                            onClose = {},
                        )
                    }
                }
            }

            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("build_tab_create")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("build_tab_object")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("build_tab_shape")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()

            assertEquals(BuildStudioTab.SHAPE, lastSelectedTab)
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun undoRedoButtonsRemainMountedWhenSingleCreateTabIsShown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setConnectionState(app.host.session, ConnectionState.CONNECTED)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.width(336.dp).height(520.dp)) {
                    BuildStudioSheet(
                        host = app.host,
                        selectedObject = null,
                        onClose = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("themed_segmented_subview_bar").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("build_studio_undo_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("build_studio_redo_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun headerReclaimsWidthAt336dpAnd340dpWithUndoRedoInTabRow() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            setConnectionState(app.host.session, ConnectionState.CONNECTED)
            val obj = prim(localId = 803L)
            app.host.session.scene.putForTest(obj)
            val longTitle = "Architectural Courtyard Fountain Pavilion"
            setObjectProperties(
                app.host.session,
                mapOf(
                    obj.fullId!! to ObjectInspectInfo(
                        objectId = obj.fullId!!,
                        name = longTitle,
                    ),
                ),
            )

            var sheetWidth by mutableStateOf(336.dp)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(sheetWidth).height(600.dp)) {
                        BuildStudioSheet(
                            host = app.host,
                            selectedObject = obj,
                            initialTab = BuildStudioTab.OBJECT,
                            onClose = {},
                        )
                    }
                }
            }

            for (widthDp in listOf(336.dp, 340.dp)) {
                sheetWidth = widthDp
                composeRule.waitForIdle()

                val titleBounds = composeRule.onAllNodesWithText(longTitle)
                    .onFirst()
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                val collapseBounds = composeRule.onNodeWithTag("build_studio_collapse_toggle")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                val undoBounds = composeRule.onNodeWithTag("build_studio_undo_button")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                val redoBounds = composeRule.onNodeWithTag("build_studio_redo_button")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()

                val availableTitleWidth = collapseBounds.left - titleBounds.left
                assertTrue(
                    "Available header title width ($availableTitleWidth) at $widthDp should be >= 180.dp after moving undo/redo out of header",
                    availableTitleWidth >= 180.dp,
                )
                assertTrue(
                    "Undo button (top=${undoBounds.top}) should sit below header collapse button (bottom=${collapseBounds.bottom}) at $widthDp",
                    undoBounds.top >= collapseBounds.bottom - 2.dp,
                )
                assertTrue(
                    "Redo button (top=${redoBounds.top}) should sit below header collapse button (bottom=${collapseBounds.bottom}) at $widthDp",
                    redoBounds.top >= collapseBounds.bottom - 2.dp,
                )
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun collapsedStateHidesPinnedTabAndUndoRow() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setConnectionState(app.host.session, ConnectionState.CONNECTED)
        val obj = prim(localId = 804L)
        app.host.session.scene.putForTest(obj)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.width(340.dp).height(520.dp)) {
                    BuildStudioSheet(
                        host = app.host,
                        selectedObject = obj,
                        initialTab = BuildStudioTab.OBJECT,
                        collapsedOverride = true,
                        onToggleCollapsedOverride = {},
                        onClose = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_studio_collapse_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("build_studio_tab_row").assertDoesNotExist()
        composeRule.onNodeWithTag("build_studio_undo_button").assertDoesNotExist()
        composeRule.onNodeWithTag("build_studio_redo_button").assertDoesNotExist()
        composeRule.onNodeWithTag("build_studio_tab_body").assertDoesNotExist()
    }
}
