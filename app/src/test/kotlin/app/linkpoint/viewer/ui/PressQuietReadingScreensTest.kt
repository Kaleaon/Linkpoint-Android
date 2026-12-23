package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.KeywordAlertStyleResolver
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class PressQuietReadingScreensTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val pressPack by lazy { LayoutPacks.byKey("press") }
    private val boxPack by lazy { LayoutPacks.ALL.first { it.look.card == CardStyle.BOX } }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    @Test
    fun pressQuietChatRowUsesTransparentFillNoFourSidedBorderAndBottomRule() {
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pressPack)
            val extra = buildLinkpointExtraColors(palette, pressPack)
            val look = LookResolver.resolve(pressPack, cs, extra)
            val alertStyle = KeywordAlertStyleResolver.resolveFromAccent(
                rawAccent = extra.warn,
                baseSurface = cs.surfaceContainer,
                onSurface = cs.onSurface,
            )

            assertEquals(CardStyle.QUIET, look.look.card)

            val standard = resolveChatTranscriptRowSurfaceStyle(
                look = look,
                colorScheme = cs,
                bubbleBg = cs.surfaceContainer,
                bubbleBorder = cs.outlineVariant.copy(alpha = 0.45f),
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = false,
                isHistorical = false,
                isActiveSearchMessage = false,
            )
            assertEquals(Color.Transparent, standard.containerColor)
            assertNull(standard.border)
            assertEquals(1.dp, standard.bottomRuleWidth)
            assertEquals(look.headerDividerColor, standard.bottomRuleColor)
            assertEquals(0.dp, standard.startAccentBarWidth)
            assertTrue(
                "${palette.key}: quiet bottom rule must meet WCAG AA chrome contrast >= 3.0:1",
                ColorContrast.contrastRatio(standard.bottomRuleColor, cs.surface) >= ColorContrast.WCAG_AA_CHROME,
            )

            val keyword = resolveChatTranscriptRowSurfaceStyle(
                look = look,
                colorScheme = cs,
                bubbleBg = alertStyle.bubbleSurface,
                bubbleBorder = alertStyle.bubbleBorder,
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = true,
                isHistorical = false,
                isActiveSearchMessage = false,
            )
            assertEquals(Color.Transparent, keyword.containerColor)
            assertNull(keyword.border)
            assertEquals(1.dp, keyword.bottomRuleWidth)
            assertEquals(3.dp, keyword.startAccentBarWidth)
            assertTrue(
                "${palette.key}: quiet keyword accent must meet WCAG AA chrome contrast >= 3.0:1",
                ColorContrast.contrastRatio(keyword.startAccentBarColor, cs.surface) >= ColorContrast.WCAG_AA_CHROME,
            )

            val historicalKeyword = resolveChatTranscriptRowSurfaceStyle(
                look = look,
                colorScheme = cs,
                bubbleBg = alertStyle.historicalBubbleSurface,
                bubbleBorder = alertStyle.historicalBubbleBorder,
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = true,
                isHistorical = true,
                isActiveSearchMessage = false,
            )
            assertEquals(Color.Transparent, historicalKeyword.containerColor)
            assertNull(historicalKeyword.border)
            assertEquals(3.dp, historicalKeyword.startAccentBarWidth)

            val activeSearch = resolveChatTranscriptRowSurfaceStyle(
                look = look,
                colorScheme = cs,
                bubbleBg = cs.surfaceContainer,
                bubbleBorder = cs.outlineVariant.copy(alpha = 0.45f),
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = false,
                isHistorical = false,
                isActiveSearchMessage = true,
            )
            assertEquals(Color.Transparent, activeSearch.containerColor)
            assertNull(activeSearch.border)
            assertEquals(2.dp, activeSearch.bottomRuleWidth)
            assertEquals(3.dp, activeSearch.startAccentBarWidth)
            assertTrue(
                "${palette.key}: quiet active search accent must meet WCAG AA chrome contrast >= 3.0:1",
                ColorContrast.contrastRatio(activeSearch.startAccentBarColor, cs.surface) >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun boxedLayoutPackPreservesFilledAndFourSidedBorderedChatRows() {
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, boxPack)
        val extra = buildLinkpointExtraColors(palette, boxPack)
        val look = LookResolver.resolve(boxPack, cs, extra)
        val alertStyle = KeywordAlertStyleResolver.resolveFromAccent(
            rawAccent = extra.warn,
            baseSurface = cs.surfaceContainer,
            onSurface = cs.onSurface,
        )

        val standard = resolveChatTranscriptRowSurfaceStyle(
            look = look,
            colorScheme = cs,
            bubbleBg = cs.surfaceContainer,
            bubbleBorder = cs.outlineVariant.copy(alpha = 0.45f),
            resolvedAlertStyle = alertStyle,
            isKeywordMatch = false,
            isHistorical = false,
            isActiveSearchMessage = false,
        )
        assertEquals(cs.surfaceContainer, standard.containerColor)
        assertNotEquals(Color.Transparent, standard.containerColor)
        assertNotNull(standard.border)
        assertEquals(0.dp, standard.bottomRuleWidth)
        assertEquals(0.dp, standard.startAccentBarWidth)

        val activeSearch = resolveChatTranscriptRowSurfaceStyle(
            look = look,
            colorScheme = cs,
            bubbleBg = cs.surfaceContainer,
            bubbleBorder = cs.outlineVariant.copy(alpha = 0.45f),
            resolvedAlertStyle = alertStyle,
            isKeywordMatch = false,
            isHistorical = false,
            isActiveSearchMessage = true,
        )
        assertNotNull(activeSearch.border)
        assertTrue(activeSearch.border!!.width >= 2.dp)
        assertEquals(0.dp, activeSearch.bottomRuleWidth)
        assertEquals(0.dp, activeSearch.startAccentBarWidth)
    }

    @Test
    fun profileFeedbackBannerAndGroupBadgeInheritCardBorderDefaultsAcrossPressAndBox() {
        val palette = Palettes.ALL.first()
        val pressCs = buildLinkpointColorScheme(palette, pressPack)
        val pressLook = LookResolver.resolve(pressPack, pressCs, buildLinkpointExtraColors(palette, pressPack))
        val boxCs = buildLinkpointColorScheme(palette, boxPack)
        val boxLook = LookResolver.resolve(boxPack, boxCs, buildLinkpointExtraColors(palette, boxPack))

        val pressFeedback = resolveThemedSurfaceStyle(
            look = pressLook,
            colorScheme = pressCs,
            role = ThemedSurfaceRole.TILE,
            containerColor = pressCs.secondaryContainer,
            contentColor = pressCs.onSecondaryContainer,
        )
        val pressBadge = resolveThemedSurfaceStyle(
            look = pressLook,
            colorScheme = pressCs,
            role = ThemedSurfaceRole.BADGE,
            containerColor = pressCs.surfaceContainerHigh,
        )
        assertNull("Press feedback banner must inherit border = null", pressFeedback.border)
        assertNull("Press group badge must inherit border = null", pressBadge.border)

        val boxFeedback = resolveThemedSurfaceStyle(
            look = boxLook,
            colorScheme = boxCs,
            role = ThemedSurfaceRole.TILE,
            containerColor = boxCs.secondaryContainer,
            contentColor = boxCs.onSecondaryContainer,
        )
        val boxBadge = resolveThemedSurfaceStyle(
            look = boxLook,
            colorScheme = boxCs,
            role = ThemedSurfaceRole.BADGE,
            containerColor = boxCs.surfaceContainerHigh,
        )
        assertNotNull("Boxed feedback banner must keep bordered container", boxFeedback.border)
        assertNotNull("Boxed group badge must keep bordered container", boxBadge.border)
    }

    @Test
    fun pressChatScreenRendersMessagesAndPreservesTagsAndClickHandlers() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, SELF_ID)
        host.setChatLogsEnabled(false)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 101L,
                    kind = ChatKind.LOCAL,
                    fromId = PEER_ID,
                    fromName = "Elena Vance",
                    text = "Welcome to the Press reading room.",
                    timestampMs = 1_700_000_000_000L,
                ),
                ChatEntry(
                    id = 102L,
                    kind = ChatKind.LOCAL,
                    fromId = SELF_ID,
                    fromName = "You",
                    text = "Outgoing reply without boxed border.",
                    timestampMs = 1_700_000_060_000L,
                    outgoing = true,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ChatScreen(host = host)
                }
            }
        }

        composeRule.onNodeWithTag("chat_message_row_101").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_message_row_102").assertIsDisplayed()
        composeRule.onNodeWithText("Welcome to the Press reading room.").assertIsDisplayed()
        composeRule.onNodeWithText("Outgoing reply without boxed border.").assertIsDisplayed()
    }

    @Test
    fun pressNotecardReaderRendersThemedCardAttachmentRowAndPreservesCallbacks() {
        var copiedItemId: UUID? = null
        val embeddedItem = NotecardEmbeddedItem(
            extCharIndex = 0,
            itemId = ITEM_ID,
            name = "Cordova Courtyard Landmark",
            description = "Public arrival point",
            assetType = 3,
            invType = 3,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                NotecardReaderBottomSheet(
                    notecardKey = "press-quiet-note",
                    title = "Field Guide",
                    loading = false,
                    error = null,
                    body = "Editorial body copy.",
                    embeddedItems = listOf(embeddedItem),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = { copiedItemId = it.itemId },
                )
            }
        }

        composeRule.onNodeWithTag("notecard_attachment_row_0").assertIsDisplayed()
        composeRule.onNodeWithText("Cordova Courtyard Landmark").assertIsDisplayed()
        composeRule.onNodeWithTag("notecard_attachment_copy_button_0").performClick()
        composeRule.waitForIdle()
        assertEquals(ITEM_ID, copiedItemId)
    }

    @Test
    fun pressProfileScreenRendersGroupBadgesAndFeedbackBanner() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, SELF_ID)
        setSessionFlow(
            host.session,
            "_groups",
            listOf(
                GroupInfo(
                    id = GROUP_ID,
                    name = "Press Reading Guild",
                    acceptNotices = true,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_PROFILE, "2nd_life")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ProfileScreen(
                        host = host,
                        selfIdOverride = SELF_ID,
                        loadProfile = {
                            AvatarProfile(
                                id = SELF_ID,
                                about = "Editorial reader profile.",
                                bornOn = "04/12/2018",
                                partnerId = null,
                                profileUrl = "",
                                flags = 0L,
                            )
                        },
                        loadPicks = { emptyList() },
                        onCopyToClipboard = { _, _, _ -> true },
                    )
                }
            }
        }

        composeRule.onNodeWithText("Press Reading Guild").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_overflow_btn").performClick()
        composeRule.onNodeWithTag("profile_menu_share").performClick()
        composeRule.onNodeWithTag("resident_pass_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("qr_sheet_copy_button").performClick()
        composeRule.onNodeWithTag("profile_feedback_banner").assertIsDisplayed()
    }

    private companion object {
        val SELF_ID: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val PEER_ID: UUID = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val ITEM_ID: UUID = UUID.fromString("33333333-4444-5555-6666-777777777777")
        val GROUP_ID: UUID = UUID.fromString("44444444-5555-6666-7777-888888888888")
    }
}
