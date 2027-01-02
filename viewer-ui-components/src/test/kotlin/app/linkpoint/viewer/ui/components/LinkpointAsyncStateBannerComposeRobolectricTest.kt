package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LinkpointAsyncStateBannerComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private data class BorderInfo(
        val width: Dp,
        val color: Color?,
    )

    private fun hasLiveRegion(mode: LiveRegionMode): SemanticsMatcher = SemanticsMatcher(
        description = "LiveRegion == $mode",
    ) { node ->
        SemanticsProperties.LiveRegion in node.config &&
            node.config[SemanticsProperties.LiveRegion] == mode
    }

    private fun collectSubtreeLayoutInfos(rootLayoutInfo: LayoutInfo): List<LayoutInfo> {
        val result = mutableListOf<LayoutInfo>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(rootLayoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            result.add(current)
            val childrenMethod = runCatching { current.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: runCatching { current.javaClass.getMethod("getChildren") }.getOrNull()
            val children = childrenMethod?.invoke(current) as? List<*>
            children?.filterIsInstance<LayoutInfo>()?.let(queue::addAll)
        }
        return result
    }

    private fun extractBorders(layoutInfo: LayoutInfo): List<BorderInfo> = collectSubtreeLayoutInfos(layoutInfo).flatMap { info ->
        info.getModifierInfo().mapNotNull { modInfo ->
            val modifier = modInfo.modifier
            if (!modifier.javaClass.name.contains("BorderModifier")) return@mapNotNull null
            val widthField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                .mapNotNull { cls -> runCatching { cls.getDeclaredField("width") }.getOrNull() }
                .firstOrNull()
            val brushField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                .mapNotNull { cls -> runCatching { cls.getDeclaredField("brush") }.getOrNull() }
                .firstOrNull()
            val width = widthField?.let { field ->
                field.isAccessible = true
                when (val raw = field.get(modifier)) {
                    is Dp -> raw
                    is Float -> raw.dp
                    else -> null
                }
            } ?: return@mapNotNull null
            val color = brushField?.let { field ->
                field.isAccessible = true
                (field.get(modifier) as? SolidColor)?.value
            }
            BorderInfo(width = width, color = color)
        }
    }

    @Test
    fun asyncStateContainerErrorAndTimedOutUseAssertiveLiveRegionAndEmptyUsesPolite() {
        var errorRetries = 0
        var timeoutRetries = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.COMPACT) {
                Column(modifier = Modifier.width(480.dp)) {
                    LinkpointAsyncStateContainer<Unit>(
                        state = AsyncLoadState.Error("Profile failed to load"),
                        onRetry = { errorRetries++ },
                        testTagPrefix = "profile_err",
                    ) {}
                    LinkpointAsyncStateContainer<Unit>(
                        state = AsyncLoadState.TimedOut("Grid search timed out"),
                        onRetry = { timeoutRetries++ },
                        testTagPrefix = "search_timeout",
                    ) {}
                    LinkpointAsyncStateContainer<Unit>(
                        state = AsyncLoadState.Empty("No picks yet"),
                        testTagPrefix = "picks_empty",
                    ) {}
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("profile_err_error").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Profile failed to load")
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Assertive))
        val _ = composeRule.onNodeWithTag("search_timeout_timeout").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Grid search timed out")
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Assertive))
        val _ = composeRule.onNodeWithTag("picks_empty_empty")
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("No picks yet")
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Polite))

        val errorRetryNode = composeRule.onNodeWithTag("profile_err_retry")
        val errorRetryBounds = errorRetryNode.getUnclippedBoundsInRoot()
        assertTrue("Retry touch target width must be >= 48.dp", errorRetryBounds.width >= 48.dp)
        assertTrue("Retry touch target height must be >= 48.dp", errorRetryBounds.height >= 48.dp)
        val _ = errorRetryNode.performClick()

        val timeoutRetryNode = composeRule.onNodeWithTag("search_timeout_retry")
        val timeoutRetryBounds = timeoutRetryNode.getUnclippedBoundsInRoot()
        assertTrue("Timeout retry touch target width must be >= 48.dp", timeoutRetryBounds.width >= 48.dp)
        assertTrue("Timeout retry touch target height must be >= 48.dp", timeoutRetryBounds.height >= 48.dp)
        val _ = timeoutRetryNode.performClick()
        composeRule.waitForIdle()

        assertEquals(1, errorRetries)
        assertEquals(1, timeoutRetries)
    }

    @Test
    fun asyncFailureCardPlacesRetryInlineOnWideViewportAndStacksBelowOnCompactWidthOr130FontScale() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.COMPACT) {
                Column {
                    CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1.0f)) {
                        Box(modifier = Modifier.width(480.dp)) {
                            LinkpointAsyncStateContainer<Unit>(
                                state = AsyncLoadState.Error("Wide error message"),
                                onRetry = {},
                                testTagPrefix = "wide_err",
                            ) {}
                        }
                        Box(modifier = Modifier.width(360.dp)) {
                            LinkpointAsyncStateContainer<Unit>(
                                state = AsyncLoadState.Error("Narrow error message"),
                                onRetry = {},
                                testTagPrefix = "narrow_err",
                            ) {}
                        }
                    }
                    CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1.3f)) {
                        Box(modifier = Modifier.width(480.dp)) {
                            LinkpointAsyncStateContainer<Unit>(
                                state = AsyncLoadState.Error("Large font error message"),
                                onRetry = {},
                                testTagPrefix = "large_font_err",
                            ) {}
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val wideBanner = composeRule.onNodeWithTag("wide_err_error").getUnclippedBoundsInRoot()
        val wideRetry = composeRule.onNodeWithTag("wide_err_retry").getUnclippedBoundsInRoot()
        assertTrue(
            "Wide viewport (480.dp, 1.0x) must place retry inline on the right side of the banner",
            wideRetry.left > wideBanner.left + 200.dp,
        )

        val narrowBanner = composeRule.onNodeWithTag("narrow_err_error").getUnclippedBoundsInRoot()
        val narrowRetry = composeRule.onNodeWithTag("narrow_err_retry").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact width (360.dp < 400.dp) must stack retry below message at start edge",
            narrowRetry.left < narrowBanner.left + 100.dp && narrowRetry.top > narrowBanner.top + 20.dp,
        )

        val largeFontBanner = composeRule.onNodeWithTag("large_font_err_error").getUnclippedBoundsInRoot()
        val largeFontRetry = composeRule.onNodeWithTag("large_font_err_retry").getUnclippedBoundsInRoot()
        assertTrue(
            "Large font scale (1.3f >= 1.3f) must stack retry below message even at 480.dp width",
            largeFontRetry.left < largeFontBanner.left + 100.dp && largeFontRetry.top > largeFontBanner.top + 20.dp,
        )
    }

    @Test
    fun linkpointInlineStatusBannerPreservesLiveRegionsTouchTargetsAndAdaptiveStacking() {
        var retried = 0
        var dismissed = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.COMPACT) {
                Column {
                    CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1.0f)) {
                        Box(modifier = Modifier.width(360.dp)) {
                            LinkpointInlineStatusBanner(
                                feedback = AsyncActionFeedback.Error("Inventory attach failed"),
                                onRetry = { retried++ },
                                onDismiss = { dismissed++ },
                                retryLabel = "Retry attach",
                                dismissLabel = "Dismiss attach",
                                testTag = "inline_err_compact",
                            )
                        }
                        Box(modifier = Modifier.width(480.dp)) {
                            LinkpointInlineStatusBanner(
                                feedback = AsyncActionFeedback.Success("Outfit worn"),
                                onDismiss = { dismissed++ },
                                dismissLabel = "Dismiss ok",
                                testTag = "inline_ok_wide",
                            )
                        }
                        LinkpointInlineStatusBanner(
                            feedback = AsyncActionFeedback.Idle,
                            testTag = "inline_idle",
                        )
                        LinkpointInlineStatusBanner(
                            feedback = AsyncActionFeedback.Running("Attaching…"),
                            testTag = "inline_running",
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inline_err_compact").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Inventory attach failed")
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Assertive))
        val _ = composeRule.onNodeWithTag("inline_ok_wide").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Outfit worn")
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Polite))
        val _ = composeRule.onNodeWithTag("inline_running").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "inline_idle")).fetchSemanticsNodes().size)

        val retryNode = composeRule.onNodeWithText("Retry attach")
        val retryBounds = retryNode.getUnclippedBoundsInRoot()
        assertTrue("Inline error retry width >= 48.dp", retryBounds.width >= 48.dp)
        assertTrue("Inline error retry height >= 48.dp", retryBounds.height >= 48.dp)
        val errBannerBounds = composeRule.onNodeWithTag("inline_err_compact").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact inline error banner (360.dp) must stack action buttons below message",
            retryBounds.top > errBannerBounds.top + 20.dp,
        )

        val dismissErrNode = composeRule.onNodeWithText("Dismiss attach")
        val dismissErrBounds = dismissErrNode.getUnclippedBoundsInRoot()
        assertTrue("Inline error dismiss width >= 48.dp", dismissErrBounds.width >= 48.dp)
        assertTrue("Inline error dismiss height >= 48.dp", dismissErrBounds.height >= 48.dp)

        val _ = retryNode.performClick()
        val _ = dismissErrNode.performClick()
        val _ = composeRule.onNodeWithText("Dismiss ok").performClick()
        composeRule.waitForIdle()

        assertEquals(1, retried)
        assertEquals(2, dismissed)
    }

    @Test
    fun asyncBannersRenderBordersOnFlatMetroSuppressOnTonalAndRestoreInHighContrast() {
        val palette = Palettes.ALL.first()
        val flatPack = LayoutPacks.ALL.first { it.look.card == CardStyle.FLAT }
        val tonalPack = LayoutPacks.ALL.first { it.look.card == CardStyle.TONAL }

        composeRule.setContent {
            Column(modifier = Modifier.width(360.dp)) {
                LinkpointTheme(palette = palette, layout = flatPack, highContrastOverride = false) {
                    LinkpointAsyncStateContainer<Unit>(
                        state = AsyncLoadState.Error("Flat standard error"),
                        testTagPrefix = "flat_std_async",
                    ) {}
                    LinkpointInlineStatusBanner(
                        feedback = AsyncActionFeedback.Success("Flat standard success"),
                        testTag = "flat_std_inline",
                    )
                }
                LinkpointTheme(palette = palette, layout = flatPack, highContrastOverride = true) {
                    LinkpointAsyncStateContainer<Unit>(
                        state = AsyncLoadState.Error("Flat HC error"),
                        testTagPrefix = "flat_hc_async",
                    ) {}
                }
                LinkpointTheme(palette = palette, layout = tonalPack, highContrastOverride = false) {
                    LinkpointAsyncStateContainer<Unit>(
                        state = AsyncLoadState.Error("Tonal standard error"),
                        testTagPrefix = "tonal_std_async",
                    ) {}
                    LinkpointInlineStatusBanner(
                        feedback = AsyncActionFeedback.Error("Tonal standard inline"),
                        testTag = "tonal_std_inline",
                    )
                }
                LinkpointTheme(palette = palette, layout = tonalPack, highContrastOverride = true) {
                    LinkpointAsyncStateContainer<Unit>(
                        state = AsyncLoadState.Error("Tonal HC error"),
                        testTagPrefix = "tonal_hc_async",
                    ) {}
                    LinkpointInlineStatusBanner(
                        feedback = AsyncActionFeedback.Error("Tonal HC inline"),
                        testTag = "tonal_hc_inline",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val flatStdAsyncBorders = extractBorders(
            composeRule.onNodeWithTag("flat_std_async_error").fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "CardStyle.FLAT (${flatPack.key}) async failure banner must render a visible border",
            flatStdAsyncBorders.any { it.width > 0.dp && it.color != null && it.color.alpha > 0f },
        )

        val flatStdInlineBorders = extractBorders(
            composeRule.onNodeWithTag("flat_std_inline").fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "CardStyle.FLAT (${flatPack.key}) inline status banner must render a visible border",
            flatStdInlineBorders.any { it.width > 0.dp && it.color != null && it.color.alpha > 0f },
        )

        val flatHcAsyncBorders = extractBorders(
            composeRule.onNodeWithTag("flat_hc_async_error").fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "CardStyle.FLAT (${flatPack.key}) High Contrast async failure banner must render a visible border",
            flatHcAsyncBorders.any { it.width > 0.dp && it.color != null && it.color.alpha > 0f },
        )

        val tonalStdAsyncBorders = extractBorders(
            composeRule.onNodeWithTag("tonal_std_async_error").fetchSemanticsNode().layoutInfo,
        )
        assertFalse(
            "CardStyle.TONAL (${tonalPack.key}) standard async failure banner must suppress border, got $tonalStdAsyncBorders",
            tonalStdAsyncBorders.any { it.width > 0.dp && it.color != null && it.color.alpha > 0f },
        )

        val tonalStdInlineBorders = extractBorders(
            composeRule.onNodeWithTag("tonal_std_inline").fetchSemanticsNode().layoutInfo,
        )
        assertFalse(
            "CardStyle.TONAL (${tonalPack.key}) standard inline status banner must suppress border, got $tonalStdInlineBorders",
            tonalStdInlineBorders.any { it.width > 0.dp && it.color != null && it.color.alpha > 0f },
        )

        val tonalHcAsyncBorders = extractBorders(
            composeRule.onNodeWithTag("tonal_hc_async_error").fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "CardStyle.TONAL (${tonalPack.key}) High Contrast async failure banner must restore border",
            tonalHcAsyncBorders.any { it.width > 0.dp && it.color != null && it.color.alpha > 0f },
        )

        val tonalHcInlineBorders = extractBorders(
            composeRule.onNodeWithTag("tonal_hc_inline").fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "CardStyle.TONAL (${tonalPack.key}) High Contrast inline status banner must restore border",
            tonalHcInlineBorders.any { it.width > 0.dp && it.color != null && it.color.alpha > 0f },
        )
    }

    @Test
    fun asyncBannersRenderCleanlyUnderFrostedGlossAndAquaPorcelainPacks() {
        val palette = Palettes.ALL.first()
        val packs = listOf(
            "frosted" to LayoutPacks.LIQUID_GLASS,
            "gloss" to LayoutPacks.FRUTIGER_AERO,
            "porcelain" to LayoutPacks.MAC_AQUA,
        )

        composeRule.setContent {
            Column(modifier = Modifier.width(360.dp)) {
                for ((prefix, pack) in packs) {
                    LinkpointTheme(palette = palette, layout = pack) {
                        LinkpointAsyncStateContainer<Unit>(
                            state = AsyncLoadState.Error("$prefix failure"),
                            onRetry = {},
                            testTagPrefix = "${prefix}_async",
                        ) {}
                        LinkpointInlineStatusBanner(
                            feedback = AsyncActionFeedback.Success("$prefix success"),
                            onDismiss = {},
                            testTag = "${prefix}_inline",
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for ((prefix, _) in packs) {
            val _ = composeRule.onNodeWithTag("${prefix}_async_error").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("$prefix failure")
                .assertIsDisplayed()
                .assert(hasLiveRegion(LiveRegionMode.Assertive))
            val _ = composeRule.onNodeWithTag("${prefix}_inline").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("$prefix success")
                .assertIsDisplayed()
                .assert(hasLiveRegion(LiveRegionMode.Polite))
        }
    }
}
