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
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import app.linkpoint.feature.social.R as FeatureSocialR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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
        fontScale: Float = 1.0f,
        languageTag: String? = null,
        subscreenHeader: ShellSubscreenHeader? = null,
        onDensityCaptured: ((compactSpacing: Dp, microSpacing: Dp) -> Unit)? = null,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            val baseConfig = LocalConfiguration.current
            val baseContext = LocalContext.current
            val baseDensity = LocalDensity.current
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
            val effectiveDensity = remember(baseDensity, fontScale) {
                Density(density = baseDensity.density, fontScale = fontScale)
            }
            val ambientWindowClass = remember(viewportWidth, viewportHeight, fontScale) {
                classifyLinkpointWindowClass(
                    widthDp = viewportWidth.value,
                    heightDp = viewportHeight.value,
                    fontScale = fontScale,
                )
            }
            CompositionLocalProvider(
                LocalConfiguration provides effectiveConfig,
                LocalContext provides effectiveContext,
                LocalDensity provides effectiveDensity,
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
                                isUltraCompactWidth = viewportWidth < 360.dp,
                                subscreenHeader = subscreenHeader,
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
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val pillLabel = app.getString(FeatureSocialR.string.pocket_mode_topbar_pill_label)
        app.host.setPocketModeEnabled(true)
        try {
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

            composeRule.onNodeWithTag("topbar_pocket_mode_pill").assertIsDisplayed()
            composeRule.onAllNodesWithText(pillLabel, useUnmergedTree = true).assertCountEquals(0)
            val accountHubButton = composeRule.onNodeWithTag("topbar_account_hub_button")
            accountHubButton.assertIsDisplayed()

            val stripBounds = composeRule.onNodeWithTag("shell_winamp_led_strip").getUnclippedBoundsInRoot()
            val trailingBounds = accountHubButton.getUnclippedBoundsInRoot()
            val trailingInset = stripBounds.right - trailingBounds.right
            val expectedMaxInset = compactSpacing + microSpacing + 1.dp
            assertTrue(
                "Expected trailing inset <= $expectedMaxInset (compactSpacing=$compactSpacing + microSpacing=$microSpacing), was $trailingInset",
                trailingInset <= expectedMaxInset,
            )

            accountHubButton.performClick()
            composeRule.onNodeWithTag("account_hub_balance_button").assertIsDisplayed()
        } finally {
            app.host.setPocketModeEnabled(false)
        }
    }

    @Test
    fun phone412DpFoldsBalanceIntoOverflowWhenFullEqReserved() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val pillLabel = app.getString(FeatureSocialR.string.pocket_mode_topbar_pill_label)
        app.host.setPocketModeEnabled(true)
        try {
            renderWinampShell(
                viewportWidth = 412.dp,
                title = "World",
                subtitle = "Ahern (128, 128)",
            )

            composeRule.onNodeWithTag("topbar_pocket_mode_pill").assertIsDisplayed()
            composeRule.onAllNodesWithText(pillLabel, useUnmergedTree = true).assertCountEquals(0)
            val accountHubButton = composeRule.onNodeWithTag("topbar_account_hub_button")
            accountHubButton.assertIsDisplayed()
            accountHubButton.performClick()
            composeRule.onNodeWithTag("account_hub_balance_button").assertIsDisplayed()
        } finally {
            app.host.setPocketModeEnabled(false)
        }
    }

    @Test
    fun phone420DpKeepsBalanceInline() {
        renderWinampShell(
            viewportWidth = 420.dp,
            title = "World",
            subtitle = "Ahern (128, 128)",
        )

        val rootFullEqReserved = resolveWinampHeaderReservedLeadingWidth(
            hasSubscreenHeader = false,
            leadingEqReservedWidth = 60.dp,
        )
        assertEquals(60.dp, rootFullEqReserved)
        assertFalse(
            "Expected 420dp root header with 60dp EQ to keep balance budget unfrozen (420 - 60 = 360)",
            shouldFoldBalanceIntoOverflow(
                screenWidthDp = 420,
                reservedLeadingWidthDp = rootFullEqReserved.value,
            ),
        )
        val accountHubButton = composeRule.onNodeWithTag("topbar_account_hub_button")
        accountHubButton.assertIsDisplayed()
        accountHubButton.performClick()
        composeRule.onNodeWithTag("account_hub_balance_button").assertIsDisplayed()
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

    @Test
    fun fontScale15xCollapsesLedHeaderToSingleLineWithZeroOuterVerticalPadding() {
        val liveSubtitle = "Ahern · Resident"
        val expectedSubtitle = liveSubtitle.uppercase(Locale.getDefault())
        renderWinampShell(
            viewportWidth = 360.dp,
            title = "World",
            subtitle = liveSubtitle,
            fontScale = 1.5f,
        )

        composeRule.onNode(hasText("WORLD") and isHeading()).assertIsDisplayed()
        composeRule.onAllNodesWithText(expectedSubtitle).assertCountEquals(0)

        val stripBounds = composeRule.onNodeWithTag("shell_winamp_led_strip").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected collapsed LED strip height <= $SHELL_COMPACT_HEADER_MAX_HEIGHT at 1.5x font scale, was ${stripBounds.height}",
            stripBounds.height <= SHELL_COMPACT_HEADER_MAX_HEIGHT + 0.5.dp,
        )
    }

    @Test
    fun fontScale20xCollapsesLedHeaderToSingleLineWithZeroOuterVerticalPadding() {
        val liveSubtitle = "Ahern · Resident"
        val expectedSubtitle = liveSubtitle.uppercase(Locale.getDefault())
        renderWinampShell(
            viewportWidth = 360.dp,
            title = "World",
            subtitle = liveSubtitle,
            fontScale = 2.0f,
        )

        composeRule.onNode(hasText("WORLD") and isHeading()).assertIsDisplayed()
        composeRule.onAllNodesWithText(expectedSubtitle).assertCountEquals(0)

        val stripBounds = composeRule.onNodeWithTag("shell_winamp_led_strip").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected collapsed LED strip height <= $SHELL_COMPACT_HEADER_MAX_HEIGHT at 2.0x font scale, was ${stripBounds.height}",
            stripBounds.height <= SHELL_COMPACT_HEADER_MAX_HEIGHT + 0.5.dp,
        )
    }

    @Test
    fun landscape640x360AtFontScale20xKeepsCollapsedLedHeaderWithinCompactBounds() {
        RuntimeEnvironment.setQualifiers("w640dp-h360dp-land")
        val liveSubtitle = "Ahern · Resident"
        val expectedSubtitle = liveSubtitle.uppercase(Locale.getDefault())
        renderWinampShell(
            viewportWidth = 640.dp,
            viewportHeight = 360.dp,
            title = "World",
            subtitle = liveSubtitle,
            fontScale = 2.0f,
        )

        composeRule.onNode(hasText("WORLD") and isHeading()).assertIsDisplayed()
        composeRule.onAllNodesWithText(expectedSubtitle).assertCountEquals(0)

        val stripBounds = composeRule.onNodeWithTag("shell_winamp_led_strip").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected collapsed LED strip height <= $SHELL_COMPACT_HEADER_MAX_HEIGHT on 640x360 landscape at 2.0x font scale, was ${stripBounds.height}",
            stripBounds.height <= SHELL_COMPACT_HEADER_MAX_HEIGHT + 0.5.dp,
        )
    }

    @Test
    fun ultraCompact320DpCollapsesLedHeaderToSingleLineWithZeroOuterVerticalPadding() {
        val liveSubtitle = "Ahern · Resident"
        val expectedSubtitle = liveSubtitle.uppercase(Locale.getDefault())
        renderWinampShell(
            viewportWidth = 320.dp,
            title = "World",
            subtitle = liveSubtitle,
        )

        composeRule.onNode(hasText("WORLD") and isHeading()).assertIsDisplayed()
        composeRule.onAllNodesWithText(expectedSubtitle).assertCountEquals(0)

        val stripBounds = composeRule.onNodeWithTag("shell_winamp_led_strip").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected collapsed LED strip height <= $SHELL_COMPACT_HEADER_MAX_HEIGHT on 320dp viewport, was ${stripBounds.height}",
            stripBounds.height <= SHELL_COMPACT_HEADER_MAX_HEIGHT + 0.5.dp,
        )
    }

    @Test
    fun subscreenHeaderTitleAppliesLocaleAwareUppercaseAndRootTitleTracking() {
        renderWinampShell(
            viewportWidth = 420.dp,
            title = "World",
            subtitle = "Ahern · Resident",
            languageTag = "tr-TR",
            subscreenHeader = ShellSubscreenHeader(
                title = "izmir grubu",
                onBack = {},
            ),
        )

        composeRule.onNodeWithTag("more_back_button").assertIsDisplayed()
        val titleNode = composeRule.onNode(hasText("İZMİR GRUBU") and isHeading())
        titleNode.assertIsDisplayed()

        val textLayouts = mutableListOf<TextLayoutResult>()
        val getLayoutAction = titleNode.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)
        assertNotNull("Subscreen LED title should expose GetTextLayoutResult", getLayoutAction)
        assertEquals(true, getLayoutAction!!.action?.invoke(textLayouts))
        assertTrue("Expected at least one TextLayoutResult for subscreen LED title", textLayouts.isNotEmpty())
        assertEquals(
            LayoutPacks.WINAMP.headerLetterSpacing.sp,
            textLayouts.first().layoutInput.style.letterSpacing,
        )
    }

    @Test
    fun subscreenBackButtonFoldsBalanceIntoOverflowAt404Dp() {
        // At 404dp, 404 - 48 = 356 < 360 so the 48dp Back button folds the balance budget.
        renderWinampShell(
            viewportWidth = 404.dp,
            title = "World",
            subtitle = "Ahern (128, 128)",
            subscreenHeader = ShellSubscreenHeader(
                title = "Groups",
                onBack = {},
            ),
        )

        composeRule.onNodeWithTag("winamp_eq_visualizer").assertDoesNotExist()
        val backBounds = composeRule.onNodeWithTag("more_back_button").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("Expected subscreen Back button width >= 48dp, was ${backBounds.width}", backBounds.width >= 47.5.dp)

        for (eqWidth in listOf(0.dp, 28.dp, 60.dp)) {
            val subscreenReserved = resolveWinampHeaderReservedLeadingWidth(
                hasSubscreenHeader = true,
                leadingEqReservedWidth = eqWidth,
            )
            assertEquals(48.dp, subscreenReserved)
            assertTrue(
                "Expected 404dp subscreen with 48dp Back button to fold balance (404 - 48 = 356 < 360)",
                shouldFoldBalanceIntoOverflow(
                    screenWidthDp = 404,
                    reservedLeadingWidthDp = subscreenReserved.value,
                ),
            )
        }

        val accountHubButton = composeRule.onNodeWithTag("topbar_account_hub_button")
        accountHubButton.assertIsDisplayed()
        accountHubButton.performClick()
        composeRule.onNodeWithTag("account_hub_balance_button").assertIsDisplayed()
    }

    @Test
    fun subscreenBackButtonRetainsBalanceInlineAt412Dp() {
        // At 412dp, root reserves 60dp for full EQ (412 - 60 = 352 < 360 -> folded),
        // whereas subscreen reserves 48dp for Back button (412 - 48 = 364 >= 360 -> retained).
        renderWinampShell(
            viewportWidth = 412.dp,
            title = "World",
            subtitle = "Ahern (128, 128)",
            subscreenHeader = ShellSubscreenHeader(
                title = "Groups",
                onBack = {},
            ),
        )

        composeRule.onNodeWithTag("winamp_eq_visualizer").assertDoesNotExist()
        val backBounds = composeRule.onNodeWithTag("more_back_button").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("Expected subscreen Back button width >= 48dp, was ${backBounds.width}", backBounds.width >= 47.5.dp)

        val subscreenReserved = resolveWinampHeaderReservedLeadingWidth(
            hasSubscreenHeader = true,
            leadingEqReservedWidth = 60.dp,
        )
        assertEquals(48.dp, subscreenReserved)
        assertFalse(
            "Expected 412dp subscreen with 48dp Back button to retain balance budget (412 - 48 = 364 >= 360)",
            shouldFoldBalanceIntoOverflow(
                screenWidthDp = 412,
                reservedLeadingWidthDp = subscreenReserved.value,
            ),
        )
        assertTrue(
            "Expected 412dp root with 60dp full EQ to fold balance budget (412 - 60 = 352 < 360)",
            shouldFoldBalanceIntoOverflow(
                screenWidthDp = 412,
                reservedLeadingWidthDp = resolveWinampHeaderReservedLeadingWidth(
                    hasSubscreenHeader = false,
                    leadingEqReservedWidth = 60.dp,
                ).value,
            ),
        )

        composeRule.onNodeWithTag("topbar_account_hub_button").assertIsDisplayed()
    }
}
