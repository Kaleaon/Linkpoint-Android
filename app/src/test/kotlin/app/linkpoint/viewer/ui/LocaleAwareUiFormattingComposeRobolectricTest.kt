package app.linkpoint.viewer.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.lsl.LslPreprocessorResult
import app.linkpoint.core.model.AvatarClassifiedDetail
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocaleFormatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as SocialR
import app.linkpoint.feature.worldtools.R as WorldToolsR

@RunWith(RobolectricTestRunner::class)
class LocaleAwareUiFormattingComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun formatKiBRespectsUsGermanAndArabicLocales() {
        val arabicLocale = Locale.forLanguageTag("ar-EG")
        val expectedArabicFractional = NumberFormat.getNumberInstance(arabicLocale).apply {
            maximumFractionDigits = 1
            minimumFractionDigits = 1
        }.format(1.5)
        val expectedArabicWhole = NumberFormat.getNumberInstance(arabicLocale).apply {
            maximumFractionDigits = 1
            minimumFractionDigits = 0
        }.format(64.0)

        assertEquals("1.5", formatKiB(1536, locale = Locale.US))
        assertEquals("64", formatKiB(65536, locale = Locale.US))

        assertEquals("1,5", formatKiB(1536, locale = Locale.GERMANY))
        assertEquals("64", formatKiB(65536, locale = Locale.GERMANY))

        assertEquals(expectedArabicFractional, formatKiB(1536, locale = arabicLocale))
        assertEquals(expectedArabicWhole, formatKiB(65536, locale = arabicLocale))
    }

    @Test
    fun lslPreprocessedPreviewPaneFormatsKiBUsingActiveComposeLocale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val result = LslPreprocessorResult(
            unprocessedSource = "default {}",
            preprocessedCode = "default {}",
            encodedOutput = "default {}",
            diagnostics = emptyList(),
            resolvedIncludes = emptyList(),
            strippedDeclarationsCount = 0,
            outputBytes = 1536,
            maxOutputBytes = 65536,
        )
        val config = LslPreprocessorConfig(enabled = true)
        val arabicLocale = Locale.forLanguageTag("ar-EG")
        val expectedArabicSize = formatKiB(1536, locale = arabicLocale)
        var activeConfig by mutableStateOf(Configuration(app.resources.configuration).apply { setLocale(Locale.US) })

        composeRule.setContent {
            CompositionLocalProvider(LocalConfiguration provides activeConfig) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.fillMaxSize()) {
                        LslPreprocessedPreviewPane(
                            config = config,
                            result = result,
                            isRunning = false,
                            lslTransformation = LslSyntaxTransformation(
                                keywordColor = Color.Cyan,
                                eventColor = Color.Yellow,
                                builtinColor = Color.Green,
                                stringColor = Color.Magenta,
                                commentColor = Color.Gray,
                            ),
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("lsl_preprocessed_status_text")
            .assertIsDisplayed()
            .assertTextContains("1.5", substring = true)

        activeConfig = Configuration(app.resources.configuration).apply { setLocale(Locale.GERMANY) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_preprocessed_status_text")
            .assertIsDisplayed()
            .assertTextContains("1,5", substring = true)

        activeConfig = Configuration(app.resources.configuration).apply { setLocale(arabicLocale) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_preprocessed_status_text")
            .assertIsDisplayed()
            .assertTextContains(expectedArabicSize, substring = true)
    }

    @Test
    fun classifiedDetailDialogFormatsPriceAndBidiUsingActiveComposeLocale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val detail = AvatarClassifiedDetail(
            classifiedId = UUID.fromString("00000000-0000-4000-8000-000000000101"),
            creatorId = UUID.fromString("00000000-0000-4000-8000-000000000102"),
            creationDate = 0L,
            expirationDate = 0L,
            category = 0,
            name = "Skyline Gallery",
            description = "Art gallery",
            parcelId = UUID.fromString("00000000-0000-4000-8000-000000000103"),
            parentEstate = 1L,
            snapshotId = UUID.fromString("00000000-0000-4000-8000-000000000104"),
            simName = "Ahern",
            posGlobalX = 0.0,
            posGlobalY = 0.0,
            posGlobalZ = 0.0,
            parcelName = "Gallery Plaza",
            flags = 0,
            priceForListing = 1250,
        )
        val priceTemplate = app.getString(SocialR.string.commerce_grid_search_linden_price)
        val arabicLocale = Locale.forLanguageTag("ar")
        val expectedUsSubtitle = "Gallery Plaza · Ahern · ${LocaleFormatters.formatLinden(1250, template = priceTemplate, locale = Locale.US)}"
        val expectedDeSubtitle = "Gallery Plaza · Ahern · ${LocaleFormatters.formatLinden(1250, template = priceTemplate, locale = Locale.GERMANY)}"
        val expectedArSubtitle = listOf(
            LocaleFormatters.isolateBidi("Gallery Plaza", locale = arabicLocale),
            LocaleFormatters.isolateBidi("Ahern", locale = arabicLocale),
            LocaleFormatters.formatLinden(1250, template = priceTemplate, locale = arabicLocale),
        ).joinToString(" · ")

        assertTrue(expectedUsSubtitle.endsWith("L$1,250"))
        assertTrue(expectedDeSubtitle.endsWith("L$1.250"))
        assertTrue(expectedArSubtitle.contains("${LocaleFormatters.FSI}Gallery Plaza${LocaleFormatters.PDI}"))
        assertTrue(expectedArSubtitle.contains("${LocaleFormatters.LRI}L$"))

        var activeConfig by mutableStateOf(Configuration(app.resources.configuration).apply { setLocale(Locale.US) })

        composeRule.setContent {
            CompositionLocalProvider(LocalConfiguration provides activeConfig) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    GridSearchClassifiedDetailDialog(
                        detail = detail,
                        isConnected = true,
                        onOpenCreatorProfile = {},
                        onShowOnMap = {},
                        onTeleport = {},
                        onDismiss = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithText(expectedUsSubtitle).assertIsDisplayed()

        activeConfig = Configuration(app.resources.configuration).apply { setLocale(Locale.GERMANY) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(expectedDeSubtitle).assertIsDisplayed()

        activeConfig = Configuration(app.resources.configuration).apply { setLocale(arabicLocale) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(expectedArSubtitle).assertIsDisplayed()
    }

    @Test
    fun soundScreenSpokenReadoutRateFormatsUsingActiveComposeLocaleAndTemplate() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rateTemplate = app.getString(WorldToolsR.string.settings_controls_unit_multiplier)
        val arabicLocale = Locale.forLanguageTag("ar-EG")
        val expectedUsRate = LocaleFormatters.formatMultiplier(1.25f, template = rateTemplate, locale = Locale.US)
        val expectedDeRate = LocaleFormatters.formatMultiplier(1.25f, template = rateTemplate, locale = Locale.GERMANY)
        val expectedArRate = LocaleFormatters.formatMultiplier(1.25f, template = rateTemplate, locale = arabicLocale)

        assertEquals("1.25×", expectedUsRate)
        assertEquals("1,25×", expectedDeRate)

        app.host.setAudio {
            it.copy(
                masterMuted = false,
                spokenReadoutEnabled = true,
                spokenReadoutRate = 1.25f,
            )
        }
        var activeConfig by mutableStateOf(Configuration(app.resources.configuration).apply { setLocale(Locale.US) })

        composeRule.setContent {
            CompositionLocalProvider(LocalConfiguration provides activeConfig) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SoundScreen(host = app.host)
                }
            }
        }

        // Declutter: panel starts collapsed; expand it before scrolling to its controls.
        val _ = composeRule.onNodeWithTag("sound_mixer_list")
            .performScrollToNode(hasTestTag("sound_panel_toggle_spoken_readout"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_panel_toggle_spoken_readout").performClick()
        composeRule.waitForIdle()

        val list = composeRule.onNodeWithTag("sound_mixer_list")
        val _ = list.performScrollToNode(hasTestTag("sound_spoken_readout_rate_slider"))
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText(expectedUsRate).assertIsDisplayed()

        activeConfig = Configuration(app.resources.configuration).apply { setLocale(Locale.GERMANY) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(expectedDeRate).assertIsDisplayed()

        activeConfig = Configuration(app.resources.configuration).apply { setLocale(arabicLocale) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(expectedArRate).assertIsDisplayed()
    }
}
