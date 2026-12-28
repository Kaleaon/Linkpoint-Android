package app.linkpoint.viewer.ui

import android.content.res.Configuration
import android.os.LocaleList
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h1400dp")
class WinampClassicShellLedReadoutRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun renderWinampShell(
        viewportWidth: Dp,
        viewportHeight: Dp = 800.dp,
        title: String = "World",
        subtitle: String = "Ahern · Resident",
        isWide: Boolean = false,
        languageTag: String? = null,
        onDensityCaptured: ((compactSpacing: Dp, microSpacing: Dp) -> Unit)? = null,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            val baseConfig = LocalConfiguration.current
            val baseContext = LocalContext.current
            val effectiveConfig = remember(baseConfig, languageTag) {
                if (languageTag != null) {
                    Configuration(baseConfig).apply {
                        setLocales(LocaleList(Locale.forLanguageTag(languageTag)))
                    }
                } else {
                    baseConfig
                }
            }
            val effectiveContext = remember(baseContext, effectiveConfig, languageTag) {
                if (languageTag != null) {
                    baseContext.createConfigurationContext(effectiveConfig)
                } else {
                    baseContext
                }
            }
            val ambientWindowClass = remember(viewportWidth, viewportHeight) {
                classifyLinkpointWindowClass(
                    widthDp = viewportWidth.value,
                    heightDp = viewportHeight.value,
                    fontScale = 1.0f,
                )
            }
            CompositionLocalProvider(
                LocalConfiguration provides effectiveConfig,
                LocalContext provides effectiveContext,
                LocalLinkpointWindowClass provides ambientWindowClass,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.WINAMP,
                ) {
                    val densityTokens = LocalLinkpointDensity.current
                    onDensityCaptured?.invoke(densityTokens.compactSpacing, densityTokens.microSpacing)
                    Box(Modifier.width(viewportWidth).height(viewportHeight)) {
                        WinampClassicShell(
                            state = ShellChromeState(
                                title = title,
                                subtitle = subtitle,
                                balance = "L$ 1,250",
                                isWide = isWide,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.WORLD,
                                onSelectDestination = {},
                                layout = LayoutPacks.WINAMP,
                            ),
                        ) {
                            Text("Content")
                        }
                    }
                }
            }
        }
    }

    @Test
    fun compact360DpShowsRealSubtitleWithCompactEqAndHeaderTracking() {
        val liveSubtitle = "Ahern · Resident"
        val expectedSubtitle = liveSubtitle.uppercase(Locale.getDefault())
        renderWinampShell(
            viewportWidth = 360.dp,
            title = "World",
            subtitle = liveSubtitle,
        )

        composeRule.onNodeWithText(expectedSubtitle).assertIsDisplayed()
        composeRule.onAllNodesWithText("128KBPS", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("44KHZ", substring = true).assertCountEquals(0)

        val eqNode = composeRule.onNodeWithTag("winamp_eq_visualizer")
        eqNode.assertIsDisplayed()
        val eqBounds = eqNode.getUnclippedBoundsInRoot()
        assertEquals(24f, eqBounds.width.value, 0.5f)

        val titleNode = composeRule.onNode(hasText("WORLD") and isHeading())
        titleNode.assertIsDisplayed()
        val titleBounds = titleNode.getUnclippedBoundsInRoot()
        // Outer 6dp + inner 6dp + compact EQ 24dp + spacer 4dp = 40dp (saves 34dp on left + 2dp on right = 36dp)
        assertTrue(
            "Expected LED text column to start near 40dp on 360dp viewport, was ${titleBounds.left}",
            titleBounds.left <= 42.dp,
        )

        val textLayouts = mutableListOf<TextLayoutResult>()
        val getLayoutAction = titleNode.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)
        assertNotNull("LED title should expose GetTextLayoutResult", getLayoutAction)
        assertEquals(true, getLayoutAction!!.action?.invoke(textLayouts))
        assertTrue("Expected at least one TextLayoutResult for LED title", textLayouts.isNotEmpty())
        assertEquals(
            LayoutPacks.WINAMP.headerLetterSpacing.sp,
            textLayouts.first().layoutInput.style.letterSpacing,
        )
    }

    @Test
    fun wide412DpShowsFullEqAndLocalizedFallbackStatusWhenSubtitleBlank() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedFallback = app.getString(R.string.shell_classic_winamp_status_online).uppercase(Locale.getDefault())

        renderWinampShell(
            viewportWidth = 412.dp,
            title = "World",
            subtitle = "   ",
        )

        composeRule.onNodeWithText(expectedFallback).assertIsDisplayed()
        composeRule.onAllNodesWithText("128KBPS", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("44KHZ", substring = true).assertCountEquals(0)

        val eqNode = composeRule.onNodeWithTag("winamp_eq_visualizer")
        eqNode.assertIsDisplayed()
        val eqBounds = eqNode.getUnclippedBoundsInRoot()
        assertEquals(52f, eqBounds.width.value, 0.5f)

        val titleNode = composeRule.onNode(hasText("WORLD") and isHeading())
        titleNode.assertIsDisplayed()
        val textLayouts = mutableListOf<TextLayoutResult>()
        val getLayoutAction = titleNode.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)
        assertNotNull("LED title should expose GetTextLayoutResult", getLayoutAction)
        assertEquals(true, getLayoutAction!!.action?.invoke(textLayouts))
        assertTrue("Expected at least one TextLayoutResult for LED title", textLayouts.isNotEmpty())
        assertEquals(
            LayoutPacks.WINAMP.headerLetterSpacing.sp,
            textLayouts.first().layoutInput.style.letterSpacing,
        )
    }

    @Test
    fun compact360DpFoldsBalanceIntoOverflowAndTrimsTrailingInset() {
        var compactSpacing = 0.dp
        var microSpacing = 0.dp
        renderWinampShell(
            viewportWidth = 360.dp,
            title = "World",
            subtitle = "Ahern (128, 128)",
            onDensityCaptured = { compact, micro ->
                compactSpacing = compact
                microSpacing = micro
            },
        )

        composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
        val moreButton = composeRule.onNodeWithTag("topbar_more_actions_button")
        moreButton.assertIsDisplayed()

        val stripBounds = composeRule.onNodeWithTag("shell_winamp_led_strip").getUnclippedBoundsInRoot()
        val moreBounds = moreButton.getUnclippedBoundsInRoot()
        val trailingInset = stripBounds.right - moreBounds.right
        val expectedMaxInset = compactSpacing + microSpacing + 1.dp
        assertTrue(
            "Expected trailing inset <= $expectedMaxInset (compactSpacing=$compactSpacing + microSpacing=$microSpacing), was $trailingInset",
            trailingInset <= expectedMaxInset,
        )

        moreButton.performClick()
        composeRule.onNodeWithTag("topbar_balance_menu_item").assertIsDisplayed()
    }

    @Test
    fun phone412DpFoldsBalanceIntoOverflowWhenFullEqReserved() {
        renderWinampShell(
            viewportWidth = 412.dp,
            title = "World",
            subtitle = "Ahern (128, 128)",
        )

        composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
        val moreButton = composeRule.onNodeWithTag("topbar_more_actions_button")
        moreButton.assertIsDisplayed()
        moreButton.performClick()
        composeRule.onNodeWithTag("topbar_balance_menu_item").assertIsDisplayed()
    }

    @Test
    fun phone420DpKeepsBalanceInline() {
        renderWinampShell(
            viewportWidth = 420.dp,
            title = "World",
            subtitle = "Ahern (128, 128)",
        )

        composeRule.onNodeWithTag("topbar_balance_pill").assertIsDisplayed()
    }

    @Test
    fun headerUppercaseRespectsActiveLocalConfigurationLocale() {
        renderWinampShell(
            viewportWidth = 420.dp,
            title = "istanbul",
            subtitle = "izmir",
            languageTag = "tr-TR",
        )

        composeRule.onNode(hasText("İSTANBUL") and isHeading()).assertIsDisplayed()
        composeRule.onNodeWithText("İZMİR").assertIsDisplayed()
    }
}
