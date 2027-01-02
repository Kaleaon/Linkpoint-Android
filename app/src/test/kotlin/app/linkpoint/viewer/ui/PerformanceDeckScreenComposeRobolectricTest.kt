package app.linkpoint.viewer.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.BuiltInHostCuePreset
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PerformanceDeckScreenComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun performanceDeckRendersCoreSectionsAndTogglesLiveSetAndAutoAnnounce() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PerformanceDeckScreen(host = host)
            }
        }

        val list = composeRule.onNodeWithTag("performance_deck_screen")
        val _ = list.assertExists()

        // Start Set toggle updates controller state
        assertFalse(host.performanceDeckState.value.isSetActive)
        val _ = composeRule.onNodeWithTag("performance_deck_set_toggle").assertIsOff().performClick()
        composeRule.waitForIdle()
        assertTrue(host.performanceDeckState.value.isSetActive)
        val _ = composeRule.onNodeWithTag("performance_deck_set_toggle").assertIsOn()

        // Now Playing & Announcer section and Auto-Announce toggle
        val _ = list.performScrollToNode(hasTestTag("performance_deck_auto_announce_switch"))
        assertFalse(host.performanceDeckState.value.config.autoAnnounceEnabled)
        val _ = composeRule.onNodeWithTag("performance_deck_auto_announce_switch").performClick()
        composeRule.waitForIdle()
        assertTrue(host.performanceDeckState.value.config.autoAnnounceEnabled)

        // Tip Jar section
        val _ = list.performScrollToNode(hasTestTag("performance_deck_announcer_settings_toggle"))
        val settingsToggle = composeRule.onNodeWithTag("performance_deck_announcer_settings_toggle")
        val _ = settingsToggle.assertIsOff().performClick()
        val _ = settingsToggle.assertIsOn()
        val _ = settingsToggle.performClick()
        val _ = settingsToggle.assertIsOff()
        val _ = list.performScrollToNode(hasTestTag("performance_deck_tip_jar_panel"))
        val _ = composeRule.onNodeWithTag("performance_deck_tip_total").assertIsDisplayed()

        // Host Cue Pad section
        val _ = list.performScrollToNode(hasTestTag("performance_deck_cue_pad_panel"))
        val _ = composeRule.onNodeWithTag("performance_deck_cue_btn_cue_welcome").assertIsDisplayed()
        val _ = list.performScrollToNode(hasTestTag("performance_deck_cue_edit_toggle"))
        val editToggle = composeRule.onNodeWithTag("performance_deck_cue_edit_toggle")
        val _ = editToggle.assertIsOff().performClick()
        val _ = editToggle.assertIsOn()
        val _ = editToggle.performClick()
        val _ = editToggle.assertIsOff()

        // Venue Stream Switcher section
        val _ = list.performScrollToNode(hasTestTag("performance_deck_stream_switcher_panel"))
        val _ = composeRule.onNodeWithTag("performance_deck_stream_switcher_panel").assertIsDisplayed()
    }

    @Test
    fun unauthorizedResidentSeesReadOnlyNoticeAndDisabledPushToParcelButton() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.parcelAudio.addBookmark(
            label = "DJ Kael Live",
            url = "https://stream.example.com:8000/live",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PerformanceDeckScreen(host = host)
            }
        }

        val list = composeRule.onNodeWithTag("performance_deck_screen")
        val _ = list.performScrollToNode(hasTestTag("performance_deck_push_parcel_btn"))
        val _ = composeRule.onNodeWithTag("performance_deck_parcel_readonly_notice").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("performance_deck_push_parcel_btn").assertIsNotEnabled()
    }

    @Test
    fun performanceDeckStacksCuePadToSingleColumnAt360dpLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val windowInfo = object : WindowInfo {
            override val containerSize: IntSize = IntSize(360, 800)
            override val isWindowFocused: Boolean = true
        }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 1.5f),
                LocalWindowInfo provides windowInfo,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(360.dp)) {
                        PerformanceDeckScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val list = composeRule.onNodeWithTag("performance_deck_screen")
        val _ = list.performScrollToNode(hasTestTag("performance_deck_cue_pad_panel"))
        val cues = host.performanceDeckState.value.config.cueMacros
        assertTrue("Expected at least 2 default cues", cues.size >= 2)
        val firstCueBounds = composeRule.onNodeWithTag("performance_deck_cue_btn_${cues[0].id}")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val secondCueBounds = composeRule.onNodeWithTag("performance_deck_cue_btn_${cues[1].id}")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected HostCuePadGrid to switch to 1 column at 360dp 1.5x font scale",
            secondCueBounds.top >= firstCueBounds.bottom - 1.dp,
        )
    }

    @Test
    fun performanceDeckRelocalizesNumbersFallbackAndBuiltInCuesOnLiveLocaleSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.startPerformanceSet()
        // Edit one built-in cue to verify user-customized text is preserved across locale switches,
        // while unedited built-in cues (like cue_welcome) re-localize dynamically.
        host.updatePerformanceCueMacro(
            cueId = BuiltInHostCuePreset.REQUESTS.cueId,
            label = "My Custom Requests",
            message = "Custom request message",
        )
        host.recordPerformancePaymentNoticesForTesting(
            listOf(
                PaymentNotice(
                    id = 42L,
                    direction = PaymentDirection.INCOMING,
                    status = PaymentStatus.RECEIVED,
                    targetId = UUID(0L, 42L),
                    targetName = "",
                    isResident = true,
                    amount = 1250,
                    timestampMs = System.currentTimeMillis(),
                ),
            ),
        )

        var activeLocale by mutableStateOf(Locale.US)
        val enConfig = Configuration(app.resources.configuration).apply { setLocale(Locale.US) }
        val deConfig = Configuration(app.resources.configuration).apply { setLocale(Locale.GERMANY) }
        val enContext = app.createConfigurationContext(enConfig)
        val deContext = app.createConfigurationContext(deConfig)

        val enFallback = enContext.getString(R.string.performance_deck_resident_fallback)
        val deFallback = deContext.getString(R.string.performance_deck_resident_fallback)
        val enWelcome = enContext.getString(R.string.performance_deck_cue_welcome_label)
        val deWelcome = deContext.getString(R.string.performance_deck_cue_welcome_label)
        assertTrue("Expected distinct resident fallback for EN vs DE", enFallback != deFallback)
        assertTrue("Expected distinct welcome cue label for EN vs DE", enWelcome != deWelcome)

        composeRule.setContent {
            val localizedContext = if (activeLocale == Locale.GERMANY) deContext else enContext
            val localizedConfig = if (activeLocale == Locale.GERMANY) deConfig else enConfig
            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides localizedConfig,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PerformanceDeckScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val list = composeRule.onNodeWithTag("performance_deck_screen")
        val _ = list.performScrollToNode(hasTestTag("performance_deck_tip_jar_panel"))
        val _ = composeRule.onNodeWithTag("performance_deck_tip_total")
            .assertTextContains("1,250", substring = true)
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("performance_deck_supporter_row_42")) and hasText(enFallback, substring = true),
        ).assertIsDisplayed()
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("performance_deck_supporter_row_42")) and hasText("1,250", substring = true),
        ).assertIsDisplayed()

        val _ = list.performScrollToNode(hasTestTag("performance_deck_cue_pad_panel"))
        val _ = composeRule.onNodeWithTag("performance_deck_cue_btn_cue_welcome")
            .assertTextContains(enWelcome, substring = true)
        val _ = composeRule.onNodeWithTag("performance_deck_cue_btn_cue_requests")
            .assertTextContains("My Custom Requests", substring = true)

        // Switch locale live without leaving composition.
        composeRule.runOnIdle {
            activeLocale = Locale.GERMANY
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("performance_deck_cue_btn_cue_welcome")
            .assertTextContains(deWelcome, substring = true)
        val _ = composeRule.onNodeWithTag("performance_deck_cue_btn_cue_requests")
            .assertTextContains("My Custom Requests", substring = true)

        val _ = list.performScrollToNode(hasTestTag("performance_deck_tip_jar_panel"))
        val _ = composeRule.onNodeWithTag("performance_deck_tip_total")
            .assertTextContains("1.250", substring = true)
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("performance_deck_supporter_row_42")) and hasText(deFallback, substring = true),
        ).assertIsDisplayed()
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("performance_deck_supporter_row_42")) and hasText("1.250", substring = true),
        ).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun performanceDeckAlignsAllFivePanelsToReadingMeasureUnderDefaultAndPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var activeLayout by mutableStateOf(LayoutPacks.DEFAULT)
        val windowInfo = object : WindowInfo {
            override val containerSize: IntSize = IntSize(1280, 800)
            override val isWindowFocused: Boolean = true
        }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 1f),
                LocalWindowInfo provides windowInfo,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = activeLayout,
                ) {
                    Box(modifier = Modifier.size(1280.dp, 800.dp)) {
                        PerformanceDeckScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val panelTags = listOf(
            "performance_deck_set_header_panel",
            "performance_deck_announcer_panel",
            "performance_deck_tip_jar_panel",
            "performance_deck_cue_pad_panel",
            "performance_deck_stream_switcher_panel",
        )
        val list = composeRule.onNodeWithTag("performance_deck_screen")

        fun assertAllPanelsAligned(label: String, maxWidthDp: Float) {
            val boundsByTag = panelTags.associateWith { tag ->
                val _ = list.performScrollToNode(hasTestTag(tag))
                composeRule.waitForIdle()
                composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            }
            val reference = boundsByTag.getValue(panelTags.first())
            for ((tag, bounds) in boundsByTag) {
                val width = bounds.right.value - bounds.left.value
                assertTrue(
                    "$label: expected $tag width ($width dp) <= $maxWidthDp dp",
                    width <= maxWidthDp + 2f,
                )
                assertTrue(
                    "$label: expected $tag left (${bounds.left}) to match ${panelTags.first()} left (${reference.left})",
                    abs(bounds.left.value - reference.left.value) <= 2f,
                )
                assertTrue(
                    "$label: expected $tag right (${bounds.right}) to match ${panelTags.first()} right (${reference.right})",
                    abs(bounds.right.value - reference.right.value) <= 2f,
                )
            }
        }

        assertAllPanelsAligned(label = "Default 1280dp", maxWidthDp = 760f)

        composeRule.runOnIdle {
            activeLayout = LayoutPacks.PRESS
        }
        composeRule.waitForIdle()

        assertAllPanelsAligned(label = "Press 1280dp", maxWidthDp = 520f)
    }
}
