package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ParcelCategory
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelMedia
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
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
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ParcelDropdownAndErrorScaffoldsA11yComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun collectNodesWithLiveRegion(
        node: SemanticsNode,
        mode: LiveRegionMode,
        out: MutableList<SemanticsNode>,
    ) {
        if (node.config.getOrNull(SemanticsProperties.LiveRegion) == mode) {
            val _ = out.add(node)
        }
        node.children.forEach { child -> collectNodesWithLiveRegion(child, mode, out) }
    }

    private fun findAssertiveNodes(): List<SemanticsNode> {
        val result = mutableListOf<SemanticsNode>()
        val roots = composeRule.onAllNodes(isRoot(), useUnmergedTree = false).fetchSemanticsNodes()
        roots.forEach { root -> collectNodesWithLiveRegion(root, LiveRegionMode.Assertive, result) }
        return result
    }

    private fun SemanticsNode.joinedText(): String = config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()

    private fun hasFieldError(expectedMessage: String): SemanticsMatcher = SemanticsMatcher("SemanticsProperties.Error == '$expectedMessage'") { node ->
        node.config.getOrNull(SemanticsProperties.Error) == expectedMessage
    }

    private fun assertNoFieldError(tag: String) {
        val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
        assertNull(
            "Expected no SemanticsProperties.Error on $tag",
            node.config.getOrNull(SemanticsProperties.Error),
        )
    }

    @Test
    fun parcelMediaMimeDropdownExposesExpandedStateAndSelectedMenuItems() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val collapsedLabel = app.getString(UiComponentsR.string.a11y_state_collapsed)
        val expandedLabel = app.getString(UiComponentsR.string.a11y_state_expanded)
        val fieldLabel = app.getString(FeatureWorldToolsR.string.settings_parcel_admin_media_mime_type)
        val parcel = ParcelInfo(
            localId = 101,
            name = "Media Stage",
            description = "Media dropdown a11y test",
            areaSqm = 1024,
            ownerId = UUID.randomUUID(),
            maxPrims = 300,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "https://media.example/screen.mp4",
            media = ParcelMedia(
                url = "https://media.example/screen.mp4",
                mediaId = UUID.randomUUID(),
                autoScale = true,
                type = "video/mp4",
                description = "Stage screen",
                width = 640,
                height = 480,
                loop = false,
            ),
            parcelFlags = ParcelFlags.ALLOW_FLY,
        )
        var draft by mutableStateOf(ParcelEditDraft(parcel))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelMediaConfigCard(
                    host = app.host,
                    draft = draft,
                    canManage = true,
                    hasParcelPropertiesUpdateCap = true,
                    onDraftChange = { draft = it },
                    onChooseTexture = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText(fieldLabel, useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_media_mime_dropdown")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(hasStateDescription(collapsedLabel))
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_media_mime_dropdown")
            .assert(hasStateDescription(expandedLabel))
        val _ = composeRule.onNodeWithTag("parcel_media_mime_option_video_mp4")
            .assertIsDisplayed()
            .assertIsSelected()
        val _ = composeRule.onNodeWithTag("parcel_media_mime_option_video_webm")
            .assertIsDisplayed()
            .assertIsNotSelected()
            .performClick()
        composeRule.waitForIdle()

        assertEquals("video/webm", draft.mediaType)
        val _ = composeRule.onNodeWithTag("parcel_media_mime_dropdown")
            .assert(hasStateDescription(collapsedLabel))
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_media_mime_option_video_webm").assertIsSelected()
        val _ = composeRule.onNodeWithTag("parcel_media_mime_option_video_mp4").assertIsNotSelected()
    }

    @Test
    fun parcelSearchCategoryDropdownExposesExpandedStateAndSelectedMenuItems() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val collapsedLabel = app.getString(UiComponentsR.string.a11y_state_collapsed)
        val expandedLabel = app.getString(UiComponentsR.string.a11y_state_expanded)
        val fieldLabel = app.getString(FeatureWorldToolsR.string.settings_parcel_admin_search_category)
        val parcel = ParcelInfo(
            localId = 102,
            name = "Gallery Lot",
            description = "Category dropdown a11y test",
            areaSqm = 2048,
            ownerId = UUID.randomUUID(),
            maxPrims = 500,
            totalPrims = 25,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.ALLOW_FLY,
            category = ParcelCategory.NONE.code,
        )
        var draft by mutableStateOf(ParcelEditDraft(parcel))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelSearchListingCard(
                    host = app.host,
                    draft = draft,
                    canManage = true,
                    onDraftChange = { draft = it },
                    onChooseSnapshot = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText(fieldLabel, useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_search_category_dropdown")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(hasStateDescription(collapsedLabel))
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_search_category_dropdown")
            .assert(hasStateDescription(expandedLabel))
        val _ = composeRule.onNodeWithTag("parcel_search_category_option_${ParcelCategory.NONE.code}")
            .assertIsDisplayed()
            .assertIsSelected()
        val _ = composeRule.onNodeWithTag("parcel_search_category_option_${ParcelCategory.ARTS.code}")
            .assertIsDisplayed()
            .assertIsNotSelected()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(ParcelCategory.ARTS, draft.searchCategory)
        val _ = composeRule.onNodeWithTag("parcel_search_category_dropdown")
            .assert(hasStateDescription(collapsedLabel))
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_search_category_option_${ParcelCategory.ARTS.code}")
            .assertIsSelected()
        val _ = composeRule.onNodeWithTag("parcel_search_category_option_${ParcelCategory.NONE.code}")
            .assertIsNotSelected()
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun uriInspectorErrorDialogExposesAssertiveBannerAndReflowsActionsAt320dpAnd2xFontScale() {
        var retried = false
        var dismissed = false
        val errorMessage = "Simulator capability request failed while loading group profile."

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    UriInspectorErrorDialog(
                        title = "Group Profile",
                        message = errorMessage,
                        fallbackMessage = "Unavailable",
                        onRetry = { retried = true },
                        onDismiss = { dismissed = true },
                        dialogTestTag = "a11y_error_dialog",
                        retryTestTag = "a11y_error_dialog_retry",
                        closeTestTag = "a11y_error_dialog_close",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val assertiveNodes = findAssertiveNodes()
        assertTrue(
            "Expected LiveRegionMode.Assertive error banner containing '$errorMessage'",
            assertiveNodes.any { it.joinedText().contains(errorMessage) },
        )

        val closeNode = composeRule.onNodeWithTag("a11y_error_dialog_close")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
        val retryNode = composeRule.onNodeWithTag("a11y_error_dialog_retry")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()

        val closeBounds = closeNode.boundsInRoot
        val retryBounds = retryNode.boundsInRoot
        val overlaps = closeBounds.right > retryBounds.left &&
            retryBounds.right > closeBounds.left &&
            closeBounds.bottom > retryBounds.top &&
            retryBounds.bottom > closeBounds.top
        assertFalse("Close and Retry buttons must not overlap at 320dp / 2x font scale", overlaps)

        val _ = composeRule.onNodeWithTag("a11y_error_dialog_close").performClick()
        val _ = composeRule.onNodeWithTag("a11y_error_dialog_retry").performClick()
        assertTrue(dismissed)
        assertTrue(retried)
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun uriInspectorErrorSheetExposesAssertiveBannerAndReflowsActionsAt320dpAnd2xFontScale() {
        var retried = false
        var dismissed = false
        val errorMessage = "Simulator capability request failed while loading classified details."

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    UriInspectorErrorSheet(
                        title = "Classified",
                        message = errorMessage,
                        fallbackMessage = "Unavailable",
                        onRetry = { retried = true },
                        onDismiss = { dismissed = true },
                        sheetTestTag = "a11y_error_sheet",
                        retryTestTag = "a11y_error_sheet_retry",
                        closeTestTag = "a11y_error_sheet_close",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val assertiveNodes = findAssertiveNodes()
        assertTrue(
            "Expected LiveRegionMode.Assertive error banner containing '$errorMessage'",
            assertiveNodes.any { it.joinedText().contains(errorMessage) },
        )

        val closeNode = composeRule.onNodeWithTag("a11y_error_sheet_close")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
        val retryNode = composeRule.onNodeWithTag("a11y_error_sheet_retry")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()

        val closeBounds = closeNode.boundsInRoot
        val retryBounds = retryNode.boundsInRoot
        val overlaps = closeBounds.right > retryBounds.left &&
            retryBounds.right > closeBounds.left &&
            closeBounds.bottom > retryBounds.top &&
            retryBounds.bottom > closeBounds.top
        assertFalse("Close and Retry buttons must not overlap at 320dp / 2x font scale", overlaps)

        val _ = composeRule.onNodeWithTag("a11y_error_sheet_close").performClick()
        val _ = composeRule.onNodeWithTag("a11y_error_sheet_retry").performClick()
        assertTrue(dismissed)
        assertTrue(retried)
    }

    @Test
    fun offlineLinearArrayDialogExposesAssertiveBannerAndTargetedFieldErrors() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val invalidMessage = app.getString(R.string.offline_array_invalid)
        val state = OfflineBuildStudioState()
        val _ = state.createPrim(position = Vec3(10f, 10f, 10f))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineLinearArrayDialog(state = state, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        // Default inputs are valid (copies = 3, step = (1, 0, 0)).
        val _ = composeRule.onNodeWithTag("offline_array_apply").assertIsEnabled()
        composeRule.onNodeWithTag("offline_array_invalid_banner").assertDoesNotExist()
        assertNoFieldError("offline_array_count")
        assertNoFieldError("offline_array_step_X")
        assertNoFieldError("offline_array_step_Y")
        assertNoFieldError("offline_array_step_Z")

        // 1. Out-of-range copy count flags only count and shows assertive banner.
        composeRule.onNodeWithTag("offline_array_count").performTextClearance()
        composeRule.onNodeWithTag("offline_array_count").performTextInput("0")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_array_apply").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("offline_array_invalid_banner")
            .performScrollTo()
            .assertIsDisplayed()
        assertTrue(
            "Expected LiveRegionMode.Assertive on offline array invalid banner",
            findAssertiveNodes().any { it.joinedText().contains(invalidMessage) },
        )
        val _ = composeRule.onNodeWithTag("offline_array_count").assert(hasFieldError(invalidMessage))
        assertNoFieldError("offline_array_step_X")
        assertNoFieldError("offline_array_step_Y")
        assertNoFieldError("offline_array_step_Z")

        // Restore valid count.
        composeRule.onNodeWithTag("offline_array_count").performTextClearance()
        composeRule.onNodeWithTag("offline_array_count").performTextInput("3")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_array_apply").assertIsEnabled()

        // 2. Non-numeric X step flags only X axis.
        composeRule.onNodeWithTag("offline_array_step_X").performTextClearance()
        composeRule.onNodeWithTag("offline_array_step_X").performTextInput("abc")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_array_apply").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("offline_array_step_X").assert(hasFieldError(invalidMessage))
        assertNoFieldError("offline_array_count")
        assertNoFieldError("offline_array_step_Y")
        assertNoFieldError("offline_array_step_Z")

        // 3. Zero step vector (0, 0, 0) flags all three axes.
        composeRule.onNodeWithTag("offline_array_step_X").performTextClearance()
        composeRule.onNodeWithTag("offline_array_step_X").performTextInput("0")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_array_apply").assertIsNotEnabled()
        assertNoFieldError("offline_array_count")
        val _ = composeRule.onNodeWithTag("offline_array_step_X").assert(hasFieldError(invalidMessage))
        val _ = composeRule.onNodeWithTag("offline_array_step_Y").assert(hasFieldError(invalidMessage))
        val _ = composeRule.onNodeWithTag("offline_array_step_Z").assert(hasFieldError(invalidMessage))

        // 4. Region-bounds overflow on X only (10 + 100 * 3 = 310 > 256) flags only X.
        composeRule.onNodeWithTag("offline_array_step_X").performTextClearance()
        composeRule.onNodeWithTag("offline_array_step_X").performTextInput("100")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_array_apply").assertIsNotEnabled()
        assertNoFieldError("offline_array_count")
        val _ = composeRule.onNodeWithTag("offline_array_step_X").assert(hasFieldError(invalidMessage))
        assertNoFieldError("offline_array_step_Y")
        assertNoFieldError("offline_array_step_Z")

        // 5. Capacity overflow (9 selected prims * 64 copies = 576 > 512) flags only count.
        composeRule.onNodeWithTag("offline_array_step_X").performTextClearance()
        composeRule.onNodeWithTag("offline_array_step_X").performTextInput("1")
        repeat(8) { val _ = state.createPrim(position = Vec3(10f, 10f, 10f)) }
        state.selectAll()
        composeRule.onNodeWithTag("offline_array_count").performTextClearance()
        composeRule.onNodeWithTag("offline_array_count").performTextInput("64")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_array_apply").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("offline_array_count").assert(hasFieldError(invalidMessage))
        assertNoFieldError("offline_array_step_X")
        assertNoFieldError("offline_array_step_Y")
        assertNoFieldError("offline_array_step_Z")
    }
}
