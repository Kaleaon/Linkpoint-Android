package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.feature.social.TestFeatureSocialApp
import app.linkpoint.viewer.chat.MessageTranslationState
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AsyncLoadState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ProfileBioLinksAndHeaderStatusComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestFeatureSocialApp

    private val residentId = UUID.fromString("20000000-0000-4000-8000-000000000010")
    private val linkedAgentId = UUID.fromString("20000000-0000-4000-8000-000000000011")

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.host.pendingTeleportPrompt.value = null
        app.host.pendingLoginDestination.value = null
        app.host.profileTarget.value = null
        app.host.dismissWebLinkCaution()
    }

    @After
    fun tearDown() {
        app.host.pendingTeleportPrompt.value = null
        app.host.pendingLoginDestination.value = null
        app.host.profileTarget.value = null
        app.host.dismissWebLinkCaution()
    }

    @Test
    fun aboutTabContentInvokesHandleViewerUriForSecondLifeAndFirstLifeBioLinks() {
        val slurl = "secondlife://Starlight%20Isle/128/128/25"
        val appAgentUri = "secondlife:///app/agent/$linkedAgentId/about"
        val appTeleportUri = "secondlife:///app/teleport/Moon%20Harbor/64/64/25"
        val hopUri = "hop://grid.example:8002/Plaza/64/64/22"
        val webUrl = "https://kaleaon.example/portfolio"

        val profile = AvatarProfile(
            id = residentId,
            about = "Store: $slurl Friend: $appAgentUri Map: $appTeleportUri Hypergrid: $hopUri",
            bornOn = "2014-05-12",
            partnerId = null,
            profileUrl = "",
            flags = ProfileFlagBits.ALLOW_PUBLISH or ProfileFlagBits.AVATAR_TRANSACTED,
            flAbout = "Portfolio: $webUrl",
        )
        val dialogState = ProfileExtrasDialogState().apply {
            this.profile = profile
            this.profileState = AsyncLoadState.Loaded(profile)
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                Column {
                    dialogState.AboutTabContent(
                        host = app.host,
                        id = residentId,
                        isOwnProfile = false,
                        resolvedTitle = "Kaleaon Resident",
                        knownNames = mapOf(linkedAgentId to "Aria Linden"),
                        loadingLabel = "Loading",
                        profileLoadFailedMsg = "Failed",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("profile_extras_about_text").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_extras_fl_about_text").assertIsDisplayed()
        composeRule.onNodeWithText("Aria Linden (Profile)", substring = true).assertIsDisplayed()

        // First trigger belongs to Second Life bio (4 links: secondlife://, secondlife:///app/agent/, secondlife:///app/teleport/, hop://)
        val triggers = composeRule.onAllNodesWithTag("chat_link_menu_trigger")
        triggers[0].performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_open_link_action_0").performClick()
        composeRule.waitForIdle()
        val slurlRegion = app.host.pendingTeleportPrompt.value?.region ?: app.host.pendingLoginDestination.value?.region
        assertEquals("Starlight Isle", slurlRegion)

        app.host.pendingTeleportPrompt.value = null
        app.host.pendingLoginDestination.value = null
        triggers[0].performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_open_link_action_2").performClick()
        composeRule.waitForIdle()
        val appTeleportRegion =
            app.host.pendingTeleportPrompt.value?.region ?: app.host.pendingLoginDestination.value?.region
        assertEquals("Moon Harbor", appTeleportRegion)

        app.host.pendingTeleportPrompt.value = null
        app.host.pendingLoginDestination.value = null
        triggers[0].performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_open_link_action_3").performClick()
        composeRule.waitForIdle()
        val hopRegion = app.host.pendingTeleportPrompt.value?.region ?: app.host.pendingLoginDestination.value?.region
        assertEquals("Plaza", hopRegion)

        // Second trigger belongs to First Life bio (1 link: https://)
        triggers[1].performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_open_link_action").performClick()
        composeRule.waitForIdle()
        val webModal = app.host.pendingWebLinkModal.value
        assertNotNull(webModal)
        assertTrue(webModal!!.body.contains(webUrl) || webModal.url == webUrl)
    }

    @Test
    fun translatableTextBlockPreservesClickableLinksAcrossTranslatedAndOriginalViews() {
        val originalUrl = "https://original.example"
        val translatedUrl = "https://translated.example"
        val clickedUris = mutableListOf<String>()
        val stateHolder = mutableStateOf<MessageTranslationState?>(
            MessageTranslationState.Translated(
                translatedText = "Visit $translatedUrl",
                sourceLanguage = "es",
                targetLanguage = "en",
                showingOriginal = false,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                TranslatableTextBlock(
                    contentKey = "profile_about:$residentId",
                    rawText = "Visita $originalUrl",
                    translationState = stateHolder.value,
                    onTranslate = {},
                    onToggleOriginal = {
                        val current = stateHolder.value as MessageTranslationState.Translated
                        stateHolder.value = current.copy(showingOriginal = !current.showingOriginal)
                    },
                    onRetry = {},
                    textModifier = Modifier.testTag("profile_extras_about_text"),
                    onLinkClick = { clickedUris.add(it) },
                )
            }
        }
        composeRule.waitForIdle()

        // Translated view: link menu opens translated URL
        composeRule.onNodeWithTag("profile_extras_about_text").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_link_menu_trigger").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_open_link_action").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(translatedUrl), clickedUris)

        // Toggle back to original view: link menu opens original URL
        composeRule.onNodeWithTag("reader_translation_toggle_profile_about:$residentId").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_link_menu_trigger").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_open_link_action").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(translatedUrl, originalUrl), clickedUris)
    }

    @Test
    fun profileAboutHeaderRendersAccountAgeAndPaymentInfoStatusAndHidesAgeWhenInvalid() {
        val profileState = mutableStateOf(
            AvatarProfile(
                id = residentId,
                about = "",
                bornOn = "2014-05-12",
                partnerId = null,
                profileUrl = "",
                flags = ProfileFlagBits.AVATAR_TRANSACTED or ProfileFlagBits.ALLOW_PUBLISH,
            ),
        )
        val fixedToday = LocalDate.of(2026, 12, 12)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                ProfileAboutHeader(
                    host = app.host,
                    profile = profileState.value,
                    resolvedTitle = "Kaleaon Resident",
                    partnerName = null,
                    residentId = residentId,
                    onStatus = { _, _ -> },
                    today = fixedToday,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("profile_about_born_on")
            .assertIsDisplayed()
            .assertTextContains("2014-05-12 (12 years, 7 months)", substring = true)
        composeRule.onNodeWithTag("profile_payment_info_status")
            .assertIsDisplayed()
            .assertTextContains("Payment Info Used", substring = true)

        // Switch to Payment Info On File + blank bornOn
        composeRule.runOnIdle {
            profileState.value = profileState.value.copy(
                bornOn = "",
                flags = ProfileFlagBits.AVATAR_IDENTIFIED,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("profile_about_born_on")
            .assertIsDisplayed()
            .assertTextContains("Born: —", substring = true)
        val blankBornText = composeRule.onNodeWithTag("profile_about_born_on")
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .joinToString("") { it.text }
        assertFalse("Expected no computed account age for blank bornOn, got: $blankBornText", blankBornText.contains("("))
        composeRule.onNodeWithTag("profile_payment_info_status")
            .assertIsDisplayed()
            .assertTextContains("Payment Info On File", substring = true)

        // Switch to No Payment Info On File + invalid bornOn
        composeRule.runOnIdle {
            profileState.value = profileState.value.copy(
                bornOn = "not-a-date",
                flags = 0L,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("profile_about_born_on")
            .assertIsDisplayed()
            .assertTextContains("Born: not-a-date", substring = true)
        val invalidBornText = composeRule.onNodeWithTag("profile_about_born_on")
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .joinToString("") { it.text }
        assertFalse("Expected no computed account age for invalid bornOn, got: $invalidBornText", invalidBornText.contains("("))
        composeRule.onNodeWithTag("profile_payment_info_status")
            .assertIsDisplayed()
            .assertTextContains("No Payment Info On File", substring = true)
    }
}
