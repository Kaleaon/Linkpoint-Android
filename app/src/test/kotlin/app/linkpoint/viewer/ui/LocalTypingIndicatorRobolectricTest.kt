package app.linkpoint.viewer.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.worldtools.R as WorldToolsR

@RunWith(RobolectricTestRunner::class)
class LocalTypingIndicatorRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    private fun setLocalTypingPeers(session: ViewerSession, peers: Map<UUID, String>) {
        setSessionFlow(session, "_localTypingPeers", peers)
    }

    @Test
    fun formatLocalTypingTextHandlesSingleTwoManyBlankAndRedactedStates() {
        val aria = UUID.randomUUID()
        val kai = UUID.randomUUID()
        val maya = UUID.randomUUID()

        fun format(peers: Map<UUID, String>, redact: Boolean = false): String? = formatLocalTypingText(
            typingPeers = peers,
            redactNames = redact,
            fallbackName = "Resident",
            someoneTypingText = "Someone is typing…",
            singleTypingFormatter = { "$it is typing…" },
            twoTypingFormatter = { first, second -> "$first and $second are typing…" },
            manyTypingFormatter = { first, others ->
                if (others == 1) "$first and 1 other are typing…" else "$first and $others others are typing…"
            },
        )

        assertNull(format(emptyMap()))
        assertEquals(
            "${LocaleFormatters.isolateBidi("Aria Vance")} is typing…",
            format(linkedMapOf(aria to "Aria Vance")),
        )
        assertEquals(
            "${LocaleFormatters.isolateBidi("Aria Vance")} and ${LocaleFormatters.isolateBidi("Kai Lin")} are typing…",
            format(linkedMapOf(aria to "Aria Vance", kai to "Kai Lin")),
        )
        assertEquals(
            "${LocaleFormatters.isolateBidi("Aria Vance")} and 2 others are typing…",
            format(linkedMapOf(aria to "Aria Vance", kai to "Kai Lin", maya to "Maya")),
        )
        assertEquals(
            "${LocaleFormatters.isolateBidi("Resident")} is typing…",
            format(linkedMapOf(aria to "   ")),
        )
        assertEquals(
            "Someone is typing…",
            format(linkedMapOf(aria to "Aria Vance", kai to "Kai Lin"), redact = true),
        )
    }

    @Test
    fun localChatShowsNearbyTypingIndicatorAndRedactsUnderRlvaHideNamesAndPrivacyShield() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val aria = UUID.randomUUID()
        val kai = UUID.randomUUID()
        val maya = UUID.randomUUID()
        val collarId = UUID.randomUUID()

        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")
        host.setRlvaEnabled(false)
        host.setPrivacyShieldManualEnabled(false)
        setLocalTypingPeers(host.session, emptyMap())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatScreen(host = host)
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("local_typing_indicator").assertDoesNotExist()

        // Single nearby typer
        setLocalTypingPeers(host.session, linkedMapOf(aria to "Aria Vance"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_typing_indicator")
            .assertIsDisplayed()
            .assertTextEquals("${LocaleFormatters.isolateBidi("Aria Vance")} is typing…")

        // Two nearby typers
        setLocalTypingPeers(host.session, linkedMapOf(aria to "Aria Vance", kai to "Kai Lin"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_typing_indicator")
            .assertIsDisplayed()
            .assertTextEquals(
                "${LocaleFormatters.isolateBidi("Aria Vance")} and ${LocaleFormatters.isolateBidi("Kai Lin")} are typing…",
            )

        // Three nearby typers
        setLocalTypingPeers(host.session, linkedMapOf(aria to "Aria Vance", kai to "Kai Lin", maya to "Maya"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_typing_indicator")
            .assertIsDisplayed()
            .assertTextEquals("${LocaleFormatters.isolateBidi("Aria Vance")} and 2 others are typing…")

        // RLVa @shownames=n redacts resident names to generic copy
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(collarId, "RLV Collar", "@shownames=n")
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_typing_indicator")
            .assertIsDisplayed()
            .assertTextEquals("Someone is typing…")

        // Clear RLVa and verify Privacy Shield also redacts
        host.session.rlva.releaseObject(collarId)
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        host.setRlvaEnabled(false)
        host.setPrivacyShieldManualEnabled(true)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_typing_indicator")
            .assertIsDisplayed()
            .assertTextEquals("Someone is typing…")

        // Clearing typers hides the indicator
        host.setPrivacyShieldManualEnabled(false)
        setLocalTypingPeers(host.session, emptyMap())
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("local_typing_indicator").assertDoesNotExist()
    }

    @Test
    fun worldChatBarShowsNearbyTypingIndicatorAndRedactsUnderPrivacyShield() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val aria = UUID.randomUUID()
        val kai = UUID.randomUUID()

        host.setRlvaEnabled(false)
        host.setPrivacyShieldManualEnabled(false)
        setLocalTypingPeers(host.session, emptyMap())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldChatBar(
                    host = host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("local_typing_indicator").assertDoesNotExist()

        setLocalTypingPeers(host.session, linkedMapOf(aria to "Aria Vance", kai to "Kai Lin"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_typing_indicator")
            .assertIsDisplayed()
            .assertTextEquals(
                "${LocaleFormatters.isolateBidi("Aria Vance")} and ${LocaleFormatters.isolateBidi("Kai Lin")} are typing…",
            )

        host.setPrivacyShieldManualEnabled(true)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_typing_indicator")
            .assertIsDisplayed()
            .assertTextEquals("Someone is typing…")

        host.setPrivacyShieldManualEnabled(false)
        setLocalTypingPeers(host.session, emptyMap())
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("local_typing_indicator").assertDoesNotExist()
    }

    @Test
    fun nameplateSubtitleUsesLocalizedTypingStringResourceAndOverlayRendersTypingNameplate() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val englishFormat = app.getString(WorldToolsR.string.world_nameplate_distance_typing)
        assertEquals("8.2 m · typing…", formatAvatarNameplateSubtitle("8.2 m", isTyping = true, distanceTypingFormat = englishFormat))
        assertEquals("8.2 m", formatAvatarNameplateSubtitle("8.2 m", isTyping = false, distanceTypingFormat = englishFormat))
        assertNull(formatAvatarNameplateSubtitle(null, isTyping = true, distanceTypingFormat = englishFormat))
        assertNull(formatAvatarNameplateSubtitle("", isTyping = true, distanceTypingFormat = englishFormat))

        val germanConfig = Configuration(app.resources.configuration).apply { setLocale(Locale.GERMAN) }
        val germanFormat = app.createConfigurationContext(germanConfig).getString(WorldToolsR.string.world_nameplate_distance_typing)
        assertEquals("8.2 m · tippt…", formatAvatarNameplateSubtitle("8.2 m", isTyping = true, distanceTypingFormat = germanFormat))

        val avatarId = UUID.randomUUID()
        val labelsFlow = MutableStateFlow(
            listOf(
                ProjectedWorldLabel(
                    localId = 101L,
                    kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                    text = "Aria Vance",
                    secondaryText = "8.2 m",
                    screenX = 160f,
                    screenY = 200f,
                    distanceMeters = 8.2f,
                    avatarFullId = avatarId,
                    isTyping = true,
                ),
                ProjectedWorldLabel(
                    localId = 101L,
                    kind = ProjectedWorldLabelKind.CHAT_BUBBLE,
                    text = "Setting up the lights",
                    secondaryText = null,
                    screenX = 160f,
                    screenY = 170f,
                    distanceMeters = 8.2f,
                    avatarFullId = avatarId,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(320.dp)) {
                    ProjectedWorldLabelOverlay(
                        labelsFlow = labelsFlow,
                        visible = true,
                        allowAvatarNames = true,
                        allowChatBubbles = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }
}
