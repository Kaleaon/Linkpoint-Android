package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.viewer.DisconnectNotice
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.KeywordAlertStyleResolver
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveSegmentedSubViewBarBorder
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleStyle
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
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class PressQuietReadingScreensTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val pressPack by lazy { LayoutPacks.byKey("press") }
    private val metroPack by lazy { LayoutPacks.byKey("metro") }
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
    fun metroFlatChatRowUsesBorderlessTonalTilesAndContrastSafeStartAccentBars() {
        val metroLightPack = metroPack.copy(useVoidBackground = false)
        val cases = Palettes.ALL.map { it to metroPack } +
            Palettes.ALL.filter { it.light }.map { it to metroLightPack }

        for ((palette, pack) in cases) {
            val label = "${palette.key}/${if (pack.useVoidBackground) "void" else "light"}"
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val alertStyle = KeywordAlertStyleResolver.resolveFromAccent(
                rawAccent = extra.warn,
                baseSurface = cs.surfaceContainer,
                onSurface = cs.onSurface,
            )

            assertEquals("$label: expected CardStyle.FLAT", CardStyle.FLAT, look.look.card)
            assertNull("$label: expected null default cardBorder", look.cardBorder)

            val incoming = resolveChatTranscriptRowVisuals(
                look = look,
                colorScheme = cs,
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = false,
                isHistorical = false,
                isOutgoing = false,
                isActiveSearchMessage = false,
            ).surfaceStyle
            assertEquals("$label: incoming should use surfaceContainer fill", cs.surfaceContainer, incoming.containerColor)
            assertNotEquals("$label: incoming fill should not be transparent", Color.Transparent, incoming.containerColor)
            assertNull("$label: incoming should omit four-sided border", incoming.border)
            assertEquals(0.dp, incoming.bottomRuleWidth)
            assertEquals(Color.Transparent, incoming.bottomRuleColor)
            assertEquals(0.dp, incoming.startAccentBarWidth)
            assertEquals(Color.Transparent, incoming.startAccentBarColor)
            assertTrue("$label: incoming should defer to null cardBorder default", incoming.useDefaultBorder)

            val outgoing = resolveChatTranscriptRowVisuals(
                look = look,
                colorScheme = cs,
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = false,
                isHistorical = false,
                isOutgoing = true,
                isActiveSearchMessage = false,
            ).surfaceStyle
            assertNotEquals("$label: outgoing should use distinct tonal fill from incoming", incoming.containerColor, outgoing.containerColor)
            assertNotEquals(Color.Transparent, outgoing.containerColor)
            assertNull("$label: outgoing should omit four-sided border", outgoing.border)
            assertEquals(0.dp, outgoing.bottomRuleWidth)
            assertEquals(Color.Transparent, outgoing.bottomRuleColor)
            assertEquals(4.dp, outgoing.startAccentBarWidth)
            assertTrue(
                "$label: outgoing accent bar must meet WCAG AA chrome contrast against background",
                ColorContrast.contrastRatio(outgoing.startAccentBarColor, cs.background) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$label: outgoing accent bar must meet WCAG AA chrome contrast against bubble fill",
                ColorContrast.contrastRatio(
                    outgoing.startAccentBarColor,
                    ColorContrast.compositeOver(outgoing.containerColor, cs.background),
                ) >= ColorContrast.WCAG_AA_CHROME,
            )

            val keyword = resolveChatTranscriptRowVisuals(
                look = look,
                colorScheme = cs,
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = true,
                isHistorical = false,
                isOutgoing = false,
                isActiveSearchMessage = false,
            ).surfaceStyle
            assertEquals(alertStyle.bubbleSurface, keyword.containerColor)
            assertNull("$label: keyword match should omit four-sided border", keyword.border)
            assertEquals(0.dp, keyword.bottomRuleWidth)
            assertEquals(4.dp, keyword.startAccentBarWidth)
            assertTrue(
                "$label: keyword accent bar must meet WCAG AA chrome contrast against background",
                ColorContrast.contrastRatio(keyword.startAccentBarColor, cs.background) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$label: keyword accent bar must meet WCAG AA chrome contrast against bubble fill",
                ColorContrast.contrastRatio(
                    keyword.startAccentBarColor,
                    ColorContrast.compositeOver(keyword.containerColor, cs.background),
                ) >= ColorContrast.WCAG_AA_CHROME,
            )

            val historicalKeyword = resolveChatTranscriptRowVisuals(
                look = look,
                colorScheme = cs,
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = true,
                isHistorical = true,
                isOutgoing = true,
                isActiveSearchMessage = false,
            ).surfaceStyle
            assertEquals(alertStyle.historicalBubbleSurface, historicalKeyword.containerColor)
            assertNull("$label: historical keyword match should omit four-sided border", historicalKeyword.border)
            assertEquals(0.dp, historicalKeyword.bottomRuleWidth)
            assertEquals(4.dp, historicalKeyword.startAccentBarWidth)
            assertTrue(
                "$label: historical keyword accent bar must meet WCAG AA chrome contrast against background",
                ColorContrast.contrastRatio(historicalKeyword.startAccentBarColor, cs.background) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$label: historical keyword accent bar must meet WCAG AA chrome contrast against bubble fill",
                ColorContrast.contrastRatio(
                    historicalKeyword.startAccentBarColor,
                    ColorContrast.compositeOver(historicalKeyword.containerColor, cs.background),
                ) >= ColorContrast.WCAG_AA_CHROME,
            )

            val activeSearch = resolveChatTranscriptRowVisuals(
                look = look,
                colorScheme = cs,
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = true,
                isHistorical = false,
                isOutgoing = true,
                isActiveSearchMessage = true,
            ).surfaceStyle
            val activeSearchEffectiveBg = ColorContrast.compositeOver(activeSearch.containerColor, cs.background)
            val expectedActiveSearchColor = ColorContrast.ensureMinContrastAgainstBoth(
                fg = cs.secondary,
                bg1 = cs.background,
                bg2 = activeSearchEffectiveBg,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            assertNull("$label: active search should omit four-sided border", activeSearch.border)
            assertEquals(0.dp, activeSearch.bottomRuleWidth)
            assertEquals(4.dp, activeSearch.startAccentBarWidth)
            assertEquals(
                "$label: active search accent bar must take priority over keyword match and outgoing",
                expectedActiveSearchColor,
                activeSearch.startAccentBarColor,
            )
            assertTrue(
                "$label: active search accent bar must meet WCAG AA chrome contrast against background",
                ColorContrast.contrastRatio(activeSearch.startAccentBarColor, cs.background) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$label: active search accent bar must meet WCAG AA chrome contrast against bubble fill",
                ColorContrast.contrastRatio(activeSearch.startAccentBarColor, activeSearchEffectiveBg) >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun metroChatScreenRendersFlatIncomingAndOutgoingRows() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, SELF_ID)
        host.setChatLogsEnabled(false)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 301L,
                    kind = ChatKind.LOCAL,
                    fromId = PEER_ID,
                    fromName = "Elena Vance",
                    text = "Incoming Metro flat tonal message.",
                    timestampMs = 1_700_000_000_000L,
                ),
                ChatEntry(
                    id = 302L,
                    kind = ChatKind.LOCAL,
                    fromId = SELF_ID,
                    fromName = "You",
                    text = "Outgoing Metro message with accent bar.",
                    timestampMs = 1_700_000_060_000L,
                    outgoing = true,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ChatScreen(host = host)
                }
            }
        }

        composeRule.onNodeWithTag("chat_message_row_301").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_message_row_302").assertIsDisplayed()
        composeRule.onNodeWithText("Incoming Metro flat tonal message.").assertIsDisplayed()
        composeRule.onNodeWithText("Outgoing Metro message with accent bar.").assertIsDisplayed()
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

    @Test
    fun pressNotificationCardStyleUsesQuietBottomRulesAndBoxedKeepsBorders() {
        for (palette in Palettes.ALL) {
            val pressCs = buildLinkpointColorScheme(palette, pressPack)
            val pressExtra = buildLinkpointExtraColors(palette, pressPack)
            val pressLook = LookResolver.resolve(pressPack, pressCs, pressExtra)

            val states = listOf(
                Triple(false, false, null),
                Triple(true, false, null),
                Triple(true, false, NotificationAlertSeverity.INFO),
                Triple(true, false, NotificationAlertSeverity.WARNING),
                Triple(true, false, NotificationAlertSeverity.CRITICAL),
                Triple(true, true, NotificationAlertSeverity.CRITICAL),
            )
            for ((isUnread, isCaution, severity) in states) {
                val style = resolveNotificationCardSurfaceStyle(
                    look = pressLook,
                    colorScheme = pressCs,
                    isActive = true,
                    isUnread = isUnread,
                    isCautionCard = isCaution,
                    alertSeverity = severity,
                )
                assertEquals(Color.Transparent, style.containerColor)
                assertNull("${palette.key}: Press notification card must omit 4-sided border", style.border)
                if (isUnread || isCaution || severity != null) {
                    assertNotNull(
                        "${palette.key}: Press active/unread/severity notification must provide accent rule color",
                        style.accentBarColor,
                    )
                }
                val ruleStyle = resolveThemedCardRuleStyle(
                    look = pressLook,
                    accentBarColor = style.accentBarColor,
                    containerColor = style.containerColor,
                    colorScheme = pressCs,
                )
                assertEquals(1.dp, ruleStyle.bottomRuleWidth)
                assertTrue(
                    "${palette.key}: Press notification bottom rule must meet WCAG AA chrome contrast >= 3.0:1",
                    ColorContrast.contrastRatio(ruleStyle.ruleColor, pressCs.surface) >= ColorContrast.WCAG_AA_CHROME,
                )
            }
        }

        val palette = Palettes.ALL.first()
        val boxCs = buildLinkpointColorScheme(palette, boxPack)
        val boxLook = LookResolver.resolve(boxPack, boxCs, buildLinkpointExtraColors(palette, boxPack))
        val boxedUnread = resolveNotificationCardSurfaceStyle(
            look = boxLook,
            colorScheme = boxCs,
            isActive = true,
            isUnread = true,
            isCautionCard = false,
            alertSeverity = NotificationAlertSeverity.WARNING,
        )
        assertNotEquals(Color.Transparent, boxedUnread.containerColor)
        assertNotNull("Boxed notification card must keep 4-sided border", boxedUnread.border)
        assertNull(boxedUnread.accentBarColor)
        val boxedRule = resolveThemedCardRuleStyle(
            look = boxLook,
            accentBarColor = boxedUnread.accentBarColor,
            containerColor = boxedUnread.containerColor,
            colorScheme = boxCs,
        )
        assertEquals(0.dp, boxedRule.bottomRuleWidth)
    }

    @Test
    fun pressNoticesScreenRendersQuietNotificationCardsAndMarksUnreadOnClick() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, SELF_ID)
        val noticeId = "press-notice-1"
        val cautionId = "press-caution-2"
        setSessionFlow(
            host.session,
            "_notifications",
            listOf(
                NotificationRecord(
                    id = noticeId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.GROUP_NOTICE,
                    title = "Press Editorial Bulletin",
                    subtitle = "Reading Guild",
                    body = "Evening salon starts at 19:00 SLT.",
                    timestampMs = 1_700_000_000_000L,
                    status = NotificationStatus.UNREAD,
                ),
                NotificationRecord(
                    id = cautionId,
                    category = NotificationCategory.ACTIONABLE,
                    kind = NotificationKind.SCRIPT_PERMISSION,
                    title = "Script Permission Request",
                    subtitle = "Tip Jar",
                    body = "Requests debit permission.",
                    timestampMs = 1_700_000_060_000L,
                    status = NotificationStatus.UNREAD,
                    requiresCaution = true,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                NotificationCenterDrawer(
                    host = host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("notification_card_group_notice").assertIsDisplayed()
        composeRule.onNodeWithTag("notification_card_script_permission").assertIsDisplayed()
        composeRule.onNodeWithTag("notification_severity_accent_$noticeId", useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNodeWithTag("notification_card_group_notice").performClick()
        composeRule.waitForIdle()
        val updatedNotice = host.session.notifications.value.first { it.id == noticeId }
        assertEquals(NotificationStatus.READ, updatedNotice.status)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressChatLogHistorySheetEnforcesReadingMeasureAndRendersQuietLogRows() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, SELF_ID)
        val accountKey = host.activeAccountKey()
        host.chatLogStore.clear(accountKey, null)
        var openedLocal = false
        try {
            host.chatLogStore.append(
                accountKey,
                ChatLogRecord(
                    timestampMs = 1_700_000_000_000L,
                    channelKey = ChatLogStore.CHANNEL_LOCAL,
                    channelLabel = "Local Chat",
                    senderName = "Elena Vance",
                    message = "Archived transcript entry inside Press reading measure.",
                    outgoing = false,
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                    ChatLogHistorySheet(
                        host = host,
                        onDismiss = {},
                        onOpenLocal = { openedLocal = true },
                    )
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    composeRule.onNodeWithTag("chat_log_card_local").fetchSemanticsNode()
                    true
                }.getOrDefault(false)
            }

            val cardNode = composeRule.onNodeWithTag("chat_log_card_local")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val bounds = cardNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press archived chat log row width (${bounds.width.value} dp) to be <= 520 dp",
                bounds.width.value > 200f && bounds.width.value <= 520f + 1f,
            )
            cardNode.performClick()
            composeRule.waitForIdle()
            assertTrue("Expected tapping navigable archived chat log row to invoke onOpenLocal", openedLocal)
        } finally {
            host.chatLogStore.clear(accountKey, null)
        }
    }

    @Test
    fun pressPostDisconnectChatSheetUsesSegmentedTextTabsAndSwitchesTabs() {
        val palette = Palettes.ALL.first()
        val pressCs = buildLinkpointColorScheme(palette, pressPack)
        val pressLook = LookResolver.resolve(pressPack, pressCs, buildLinkpointExtraColors(palette, pressPack))
        val boxCs = buildLinkpointColorScheme(palette, boxPack)
        val boxLook = LookResolver.resolve(boxPack, boxCs, buildLinkpointExtraColors(palette, boxPack))

        assertEquals(SegStyle.TEXT, pressLook.look.seg)
        assertNull("Press segmented sub-view bar must omit boxed container border", resolveSegmentedSubViewBarBorder(pressLook))
        assertEquals(SegStyle.FILL, boxLook.look.seg)
        assertNotNull("Boxed segmented sub-view bar must keep bordered container", resolveSegmentedSubViewBarBorder(boxLook))

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, SELF_ID)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 201L,
                    kind = ChatKind.LOCAL,
                    fromId = PEER_ID,
                    fromName = "Maya Lin",
                    text = "Local retained message.",
                    timestampMs = 1_700_000_000_000L,
                ),
                ChatEntry(
                    id = 202L,
                    kind = ChatKind.IM,
                    fromId = PEER_ID,
                    fromName = "Maya Lin",
                    text = "IM retained message.",
                    timestampMs = 1_700_000_030_000L,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = pressPack) {
                PostDisconnectChatSheet(
                    host = host,
                    notice = DisconnectNotice(reason = "Region restarted", regionName = "Sandbox Cordova"),
                    reconnectLabel = "Reconnect",
                    canReconnect = true,
                    onDismiss = {},
                    onReconnect = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("post_disconnect_chat_tab_local").assertIsDisplayed()
        composeRule.onNodeWithTag("post_disconnect_chat_tab_im").assertIsDisplayed()
        composeRule.onNodeWithTag("post_disconnect_chat_tab_groups").assertIsDisplayed()
        composeRule.onNodeWithText("Local retained message.").assertIsDisplayed()

        composeRule.onNodeWithTag("post_disconnect_chat_tab_im").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("IM retained message.").assertIsDisplayed()
    }

    @Test
    fun pressNotecardEditorRendersThemedCardAttachmentRowsAndSupportsRemove() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val embeddedItem = NotecardEmbeddedItem(
            extCharIndex = 0,
            itemId = ITEM_ID,
            name = "Press Archive Landmark",
            description = "Editorial landmark",
            assetType = 3,
            invType = 3,
        )
        val notecardItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "Press Field Notes",
            description = "",
            assetType = 7,
            invType = 7,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                NotecardEditorDialog(
                    host = app.host,
                    mode = NotecardEditMode.Edit(
                        item = notecardItem,
                        initialText = "Editorial draft \uDBC0\uDC00",
                        embeddedItemsBlock = byteArrayOf(1, 2, 3),
                        embeddedItemCount = 1,
                        embeddedItems = listOf(embeddedItem),
                    ),
                    onSaved = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("notecard_editor_attachment_row_0").assertIsDisplayed()
        composeRule.onNodeWithText("Press Archive Landmark").assertIsDisplayed()
        composeRule.onNodeWithTag("notecard_editor_remove_attachment_0")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("notecard_editor_attachment_row_0").assertDoesNotExist()
    }

    private companion object {
        val SELF_ID: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val PEER_ID: UUID = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val ITEM_ID: UUID = UUID.fromString("33333333-4444-5555-6666-777777777777")
        val GROUP_ID: UUID = UUID.fromString("44444444-5555-6666-7777-888888888888")
    }
}
