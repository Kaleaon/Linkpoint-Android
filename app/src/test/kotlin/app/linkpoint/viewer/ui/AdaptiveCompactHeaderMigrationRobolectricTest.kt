package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.GroupAccountSummary
import app.linkpoint.core.model.GroupAccountingState
import app.linkpoint.core.model.GroupAccountingSubView
import app.linkpoint.core.model.GroupContributionResult
import app.linkpoint.core.model.GroupParcelsState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Robolectric layout invariant tests verifying that representative migrated
 * `AdaptiveCompactEntityHeader` and weighted fixed single-line rows maintain `>= 48.dp` touch
 * targets with zero `min_touch_target`, `collapsed_node`, or `text_mid_word_wrap` violations at
 * `320dp` width across `1.5x` and `2.0x` font scales.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h533dp")
class AdaptiveCompactHeaderMigrationRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val guardedRules = setOf(
        LayoutInvariantRule.MIN_TOUCH_TARGET,
        LayoutInvariantRule.COLLAPSED_NODE,
        LayoutInvariantRule.TEXT_MID_WORD_WRAP,
    )

    @After
    fun resetFontScale() {
        RuntimeEnvironment.setFontScale(1.0f)
    }

    @Test
    fun controlsSettingsResetBarHasZeroTargetOrWrapViolationsAt15x() {
        assertControlsSettingsResetBarInvariants(fontScale = 1.5f)
    }

    @Test
    fun controlsSettingsResetBarHasZeroTargetOrWrapViolationsAt20x() {
        assertControlsSettingsResetBarInvariants(fontScale = 2.0f)
    }

    @Test
    fun groupAccountingPaginationBarKeepsBothChevronsVisibleAt15x() {
        assertGroupAccountingPaginationInvariants(fontScale = 1.5f)
    }

    @Test
    fun groupAccountingPaginationBarKeepsBothChevronsVisibleAt20x() {
        assertGroupAccountingPaginationInvariants(fontScale = 2.0f)
    }

    @Test
    fun worldChatMiniFeedHeaderHasZeroTargetOrWrapViolationsAt15x() {
        assertWorldChatMiniFeedInvariants(fontScale = 1.5f)
    }

    @Test
    fun worldChatMiniFeedHeaderHasZeroTargetOrWrapViolationsAt20x() {
        assertWorldChatMiniFeedInvariants(fontScale = 2.0f)
    }

    @Test
    fun buildStudioPbrSectionHeaderHasZeroTargetOrWrapViolationsAt15x() {
        assertBuildStudioPbrSectionInvariants(fontScale = 1.5f)
    }

    @Test
    fun buildStudioPbrSectionHeaderHasZeroTargetOrWrapViolationsAt20x() {
        assertBuildStudioPbrSectionInvariants(fontScale = 2.0f)
    }

    private fun assertControlsSettingsResetBarInvariants(fontScale: Float) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        renderAt320dp(fontScale) {
            ControlsSettingsScreen(host = app.host)
        }
        val _ = composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("controls_reset_defaults_button"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("controls_reset_defaults_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        assertZeroGuardedViolations(
            surfaceId = "controls_settings_reset_bar",
            surfaceDisplayName = "Controls Settings Reset Bar",
            fontScale = fontScale,
        )
    }

    private fun assertGroupAccountingPaginationInvariants(fontScale: Float) {
        val groupId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val summary = GroupAccountSummary(
            groupId = groupId,
            requestId = UUID.fromString("22222222-3333-4444-5555-666666666666"),
            startDate = "2026-12-01",
            currentInterval = 1,
            intervalDays = 7,
            balance = 2500,
            totalCredits = 3000,
            totalDebits = 500,
            objectTaxCurrent = 0,
            lightTaxCurrent = 0,
            landTaxCurrent = 0,
            groupTaxCurrent = 0,
            parcelDirFeeCurrent = 0,
            objectTaxEstimate = 0,
            lightTaxEstimate = 0,
            landTaxEstimate = 0,
            groupTaxEstimate = 0,
            parcelDirFeeEstimate = 0,
            nonExemptMembers = 12,
            lastTaxDate = "2026-12-01",
            taxDate = "2026-12-08",
        )
        renderAt320dp(fontScale) {
            GroupLandAndMoneyTab(
                groupId = groupId,
                personalContribution = 512,
                totalContributed = 2048,
                parcelsState = GroupParcelsState(groupId = groupId, hasReceivedReply = true, complete = true),
                accountingState = GroupAccountingState(
                    groupId = groupId,
                    currentInterval = 1,
                    summary = summary,
                ),
                canViewAccounting = true,
                activeSubView = GroupAccountingSubView.PLANNING,
                onSelectSubView = {},
                onSelectInterval = {},
                onApplyContribution = { GroupContributionResult.Submitted },
                onTeleportToParcel = {},
                onRefreshParcels = {},
                onRefreshAccounting = {},
            )
        }
        val _ = composeRule.onNodeWithTag("group_land_and_money_tab")
            .performScrollToNode(hasTestTag("group_accounting_prev_period"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_accounting_prev_period")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("group_accounting_next_period")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        assertZeroGuardedViolations(
            surfaceId = "group_land_and_money_pagination",
            surfaceDisplayName = "Group Land & Money Accounting Pagination",
            fontScale = fontScale,
        )
    }

    private fun assertWorldChatMiniFeedInvariants(fontScale: Float) {
        renderAt320dp(fontScale) {
            WorldChatMiniFeed(
                lines = emptyList(),
                translationStates = emptyMap(),
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                border = null,
                shape = MaterialTheme.shapes.medium,
                onOpenFullChat = {},
                onLinkClick = { _, _ -> },
            )
        }
        val _ = composeRule.onNodeWithTag("world_chat_open_full")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        assertZeroGuardedViolations(
            surfaceId = "world_chat_mini_feed_header",
            surfaceDisplayName = "World Chat Mini Feed Header",
            fontScale = fontScale,
        )
    }

    private fun assertBuildStudioPbrSectionInvariants(fontScale: Float) {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim(OfflinePrimShapePreset.BOX)
        val backend = OfflineSceneBuildBackend(state)
        renderAt320dp(fontScale) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                BuildStudioPbrSection(
                    backend = backend,
                    liveObject = prim,
                    faceIdx = 0,
                    faceCount = 6,
                    sceneVersion = state.scene.version,
                    capabilities = emptyMap(),
                    assetDisplayNames = emptyMap(),
                    onStatus = { _, _ -> },
                    onSceneVersionRefresh = {},
                )
            }
        }
        val _ = composeRule.onNodeWithTag("build_pbr_face_state").assertIsDisplayed()
        assertZeroGuardedViolations(
            surfaceId = "build_studio_pbr_section",
            surfaceDisplayName = "Build Studio PBR Section",
            fontScale = fontScale,
        )
    }

    private fun renderAt320dp(
        fontScale: Float,
        content: @androidx.compose.runtime.Composable () -> Unit,
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(baseDensity.density, fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        content()
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun assertZeroGuardedViolations(
        surfaceId: String,
        surfaceDisplayName: String,
        fontScale: Float,
    ) {
        val configName = "phone_320dp_font_${fontScale}x"
        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = surfaceId,
            surfaceDisplayName = surfaceDisplayName,
            configName = configName,
            viewportWidthDp = 320f,
            viewportHeightDp = 533f,
            fontScale = fontScale,
        ).filter { it.rule in guardedRules }
        assertTrue(
            "Expected zero min_touch_target/collapsed_node/text_mid_word_wrap violations for " +
                "$surfaceId at $configName, got:\n${violations.joinToString("\n") { it.formatMessage() }}",
            violations.isEmpty(),
        )
    }
}
