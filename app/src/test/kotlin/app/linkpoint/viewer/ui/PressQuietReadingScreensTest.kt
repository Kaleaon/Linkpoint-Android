package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.scene.GriefGuardState
import app.linkpoint.viewer.DisconnectNotice
import app.linkpoint.viewer.GriefPanicShieldState
import app.linkpoint.viewer.KeywordAlertConfig
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.KeywordAlertStyleResolver
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SectionTitleDividerKind
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveSegmentedSubViewBarBorder
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import app.linkpoint.viewer.ui.components.shouldRouteCardBorderColorToRule
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PressQuietReadingScreensTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val boxPacks = LayoutPacks.ALL.filter { it.look.card == CardStyle.BOX }
        assertTrue(
            "Expected at least one wireframe CardStyle.BOX pack",
            boxPacks.any { LookResolver.usesWireframeHudChrome(it) },
        )
        assertTrue(
            "Expected at least one elevated CardStyle.BOX pack",
            boxPacks.any { !LookResolver.usesWireframeHudChrome(it) },
        )

        for (pack in boxPacks) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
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
            assertEquals("${pack.key}: standard containerColor", cs.surfaceContainer, standard.containerColor)
            assertNotEquals("${pack.key}: standard containerColor must not be transparent", Color.Transparent, standard.containerColor)
            assertNotNull("${pack.key}: standard border must be present", standard.border)
            assertEquals("${pack.key}: standard bottomRuleWidth", 0.dp, standard.bottomRuleWidth)
            assertEquals("${pack.key}: standard startAccentBarWidth", 0.dp, standard.startAccentBarWidth)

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
            assertNotNull("${pack.key}: activeSearch border must be present", activeSearch.border)
            val expectedActiveWidth = if (look.usesWireframeHudChrome) 1.dp else 2.dp
            assertEquals(
                "${pack.key}: activeSearch border width",
                expectedActiveWidth,
                activeSearch.border!!.width,
            )
            assertEquals("${pack.key}: activeSearch bottomRuleWidth", 0.dp, activeSearch.bottomRuleWidth)
            assertEquals("${pack.key}: activeSearch startAccentBarWidth", 0.dp, activeSearch.startAccentBarWidth)
        }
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
                Triple(true, false, NotificationAlertSeverity.SUCCESS),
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
                    successColor = pressExtra.ok,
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
    fun m3ExpressiveNotificationCardStyleOmitsBordersAndPreservesTonalFills() {
        val m3Pack = LayoutPacks.M3_EXPRESSIVE
        for (palette in Palettes.ALL) {
            val m3Cs = buildLinkpointColorScheme(palette, m3Pack)
            val m3Extra = buildLinkpointExtraColors(palette, m3Pack)
            val m3Look = LookResolver.resolve(m3Pack, m3Cs, m3Extra)

            val activeDefault = resolveNotificationCardSurfaceStyle(
                look = m3Look,
                colorScheme = m3Cs,
                isActive = true,
                isUnread = false,
                isCautionCard = false,
                alertSeverity = null,
            )
            assertEquals(m3Cs.surfaceContainerHigh, activeDefault.containerColor)
            assertNull("${palette.key}: M3_EXPRESSIVE active notification card must omit border", activeDefault.border)
            assertNull(activeDefault.accentBarColor)

            val inactive = resolveNotificationCardSurfaceStyle(
                look = m3Look,
                colorScheme = m3Cs,
                isActive = false,
                isUnread = true,
                isCautionCard = false,
                alertSeverity = null,
            )
            assertEquals(m3Cs.surfaceContainerLow, inactive.containerColor)
            assertNull("${palette.key}: M3_EXPRESSIVE inactive notification card must omit border", inactive.border)
            assertNull(inactive.accentBarColor)

            val caution = resolveNotificationCardSurfaceStyle(
                look = m3Look,
                colorScheme = m3Cs,
                isActive = true,
                isUnread = true,
                isCautionCard = true,
                alertSeverity = NotificationAlertSeverity.CRITICAL,
            )
            assertEquals(m3Cs.subtleContainerTint(ContainerTone.ERROR), caution.containerColor)
            assertNull("${palette.key}: M3_EXPRESSIVE caution notification card must omit border", caution.border)
            assertNull(caution.accentBarColor)

            val warning = resolveNotificationCardSurfaceStyle(
                look = m3Look,
                colorScheme = m3Cs,
                isActive = true,
                isUnread = true,
                isCautionCard = false,
                alertSeverity = NotificationAlertSeverity.WARNING,
            )
            assertEquals(m3Cs.subtleContainerTint(ContainerTone.TERTIARY), warning.containerColor)
            assertNull("${palette.key}: M3_EXPRESSIVE warning notification card must omit border", warning.border)

            val success = resolveNotificationCardSurfaceStyle(
                look = m3Look,
                colorScheme = m3Cs,
                isActive = true,
                isUnread = true,
                isCautionCard = false,
                alertSeverity = NotificationAlertSeverity.SUCCESS,
                successColor = m3Extra.ok,
            )
            assertNotEquals(Color.Transparent, success.containerColor)
            assertNull("${palette.key}: M3_EXPRESSIVE success notification card must omit border", success.border)
            assertNull(success.accentBarColor)

            val info = resolveNotificationCardSurfaceStyle(
                look = m3Look,
                colorScheme = m3Cs,
                isActive = true,
                isUnread = true,
                isCautionCard = false,
                alertSeverity = NotificationAlertSeverity.INFO,
            )
            assertEquals(m3Cs.subtleContainerTint(ContainerTone.PRIMARY), info.containerColor)
            assertNull("${palette.key}: M3_EXPRESSIVE info notification card must omit border", info.border)
        }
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

    @Test
    fun pressConferenceConversationRendersQuietRowsAndKeywordAlertBadge() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, SELF_ID)
        host.setChatLogsEnabled(false)
        val previousKeywordConfig = host.keywordAlertConfig.value
        host.keywordAlertConfig.value = KeywordAlertConfig(
            enabled = true,
            rawKeywords = "urgent",
            watchPrivateIm = true,
        )
        setSessionFlow(
            host.session,
            "_conferenceSessions",
            mapOf(
                CONF_ID to ConferenceSession(
                    sessionId = CONF_ID,
                    title = "Editorial Desk",
                    participantIds = setOf(PEER_ID),
                    participantNames = mapOf(PEER_ID to "Elena Vance"),
                    startedAtMs = 1_700_000_000_000L,
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_conferenceChat",
            mapOf(
                CONF_ID to listOf(
                    ConferenceChatEntry(
                        id = 301L,
                        sessionId = CONF_ID,
                        fromId = PEER_ID,
                        fromName = "Elena Vance",
                        text = "Standard conference update in Press mode.",
                        timestampMs = 1_700_000_000_000L,
                    ),
                    ConferenceChatEntry(
                        id = 302L,
                        sessionId = CONF_ID,
                        fromId = PEER_ID,
                        fromName = "Elena Vance",
                        text = "Urgent deadline notice for the pressroom.",
                        timestampMs = 1_700_000_030_000L,
                    ),
                ),
            ),
        )
        host.conferenceTarget.value = CONF_ID to "Editorial Desk"
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        try {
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
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("conference_message_row_301").assertIsDisplayed()
            composeRule.onNodeWithTag("conference_message_row_302").assertIsDisplayed()
            composeRule.onNodeWithTag("conference_keyword_alert_badge_302", useUnmergedTree = true).assertIsDisplayed()
            composeRule.onNodeWithText("Standard conference update in Press mode.").assertIsDisplayed()
            composeRule.onNodeWithText("Urgent deadline notice for the pressroom.").assertIsDisplayed()
        } finally {
            host.keywordAlertConfig.value = previousKeywordConfig
            host.conferenceTarget.value = null
        }
    }

    @Test
    fun pressProfileCardsRenderFlushHorizontallyWhileBoxedPacksKeepCardPadding() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, SELF_ID)
        setSessionFlow(
            host.session,
            "_groups",
            listOf(GroupInfo(id = GROUP_ID, name = "Press Reading Guild", acceptNotices = true)),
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
                                about = "Flush editorial biography.",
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
        composeRule.waitForIdle()

        val cardBounds = composeRule.onNodeWithTag("profile_card_2nd_life")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val bioBounds = composeRule.onNodeWithTag("profile_bio_text", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag("profile_card_groups").assertIsDisplayed()
        composeRule.onNodeWithTag("profile_card_rezzed").assertIsDisplayed()

        assertTrue(
            "Expected Press profile bio left (${bioBounds.left.value} dp) to align flush with card left (${cardBounds.left.value} dp)",
            abs(bioBounds.left.value - cardBounds.left.value) <= 1f,
        )
    }

    @Test
    fun boxedProfileCardsKeepHorizontalCardPadding() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, SELF_ID)
        setSessionFlow(
            host.session,
            "_groups",
            listOf(GroupInfo(id = GROUP_ID, name = "Boxed Reading Guild", acceptNotices = true)),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_PROFILE, "2nd_life")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = boxPack) {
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
                                about = "Boxed biography copy.",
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
        composeRule.waitForIdle()

        val cardBounds = composeRule.onNodeWithTag("profile_card_2nd_life")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val bioBounds = composeRule.onNodeWithTag("profile_bio_text", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected boxed profile bio left (${bioBounds.left.value} dp) to be inset from card left (${cardBounds.left.value} dp)",
            bioBounds.left.value >= cardBounds.left.value + 4f,
        )
    }

    @Test
    fun pressNotecardAttachmentsStackWithZeroGapAndFlushEdgesAndPreservePreviewCallback() {
        var copiedItemId: UUID? = null
        var previewedItemId: UUID? = null
        val textureItem = NotecardEmbeddedItem(
            extCharIndex = 0,
            itemId = ITEM_ID,
            name = "Press Masthead Texture",
            description = "Editorial cover",
            assetType = 0,
            invType = 0,
            assetId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"),
        )
        val landmarkItem = NotecardEmbeddedItem(
            extCharIndex = 1,
            itemId = SECOND_ITEM_ID,
            name = "Reading Room Landmark",
            description = "Second attachment",
            assetType = 3,
            invType = 3,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                NotecardReaderBottomSheet(
                    notecardKey = "press-quiet-attachments",
                    title = "Field Guide",
                    loading = false,
                    error = null,
                    body = "Editorial body copy.",
                    embeddedItems = listOf(textureItem, landmarkItem),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = { copiedItemId = it.itemId },
                    onPreviewTexture = { previewedItemId = it.itemId },
                )
            }
        }
        composeRule.waitForIdle()

        val bodyBounds = composeRule.onNodeWithTag("notecard_reader_body_text", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val row0Bounds = composeRule.onNodeWithTag("notecard_attachment_row_0")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val row1Bounds = composeRule.onNodeWithTag("notecard_attachment_row_1")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val verticalGap = row1Bounds.top.value - row0Bounds.bottom.value
        assertTrue(
            "Expected Press notecard attachment rows to stack with 0 dp gap (actual=$verticalGap dp)",
            abs(verticalGap) <= 1f,
        )
        assertTrue(
            "Expected Press notecard attachment row left (${row0Bounds.left.value} dp) to align flush with body left (${bodyBounds.left.value} dp)",
            abs(row0Bounds.left.value - bodyBounds.left.value) <= 1f,
        )

        composeRule.onNodeWithTag("notecard_attachment_direct_action_button_0").performClick()
        composeRule.onNodeWithTag("notecard_attachment_copy_button_0").performClick()
        composeRule.waitForIdle()
        assertEquals(ITEM_ID, previewedItemId)
        assertEquals(ITEM_ID, copiedItemId)
    }

    @Test
    fun boxedNotecardAttachmentsKeepNonZeroVerticalSpacing() {
        val firstItem = NotecardEmbeddedItem(
            extCharIndex = 0,
            itemId = ITEM_ID,
            name = "Boxed Texture",
            description = "First",
            assetType = 0,
            invType = 0,
        )
        val secondItem = NotecardEmbeddedItem(
            extCharIndex = 1,
            itemId = SECOND_ITEM_ID,
            name = "Boxed Landmark",
            description = "Second",
            assetType = 3,
            invType = 3,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = boxPack) {
                NotecardReaderBottomSheet(
                    notecardKey = "boxed-attachments",
                    title = "Field Guide",
                    loading = false,
                    error = null,
                    body = "Boxed body copy.",
                    embeddedItems = listOf(firstItem, secondItem),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                )
            }
        }
        composeRule.waitForIdle()

        val row0Bounds = composeRule.onNodeWithTag("notecard_attachment_row_0")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val row1Bounds = composeRule.onNodeWithTag("notecard_attachment_row_1")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val verticalGap = row1Bounds.top.value - row0Bounds.bottom.value
        assertTrue(
            "Expected boxed notecard attachment rows to preserve non-zero list spacing (actual=$verticalGap dp)",
            verticalGap >= 4f,
        )
    }

    @Test
    fun pressRadarCardsRouteBordersToQuietBottomRulesAndBoxedPacksKeepFourSidedBorders() {
        for (palette in Palettes.ALL) {
            val pressCs = buildLinkpointColorScheme(palette, pressPack)
            val pressLook = LookResolver.resolve(pressPack, pressCs, buildLinkpointExtraColors(palette, pressPack))

            for ((isSelected, isConferenceSelected) in listOf(false to false, true to false, true to true)) {
                val style = resolveRadarCardBorderStyle(
                    look = pressLook,
                    colorScheme = pressCs,
                    isSelected = isSelected,
                    isConferenceSelected = isConferenceSelected,
                )
                assertNull("${palette.key}: Press radar card must omit 4-sided border", style.border)
                assertNotNull("${palette.key}: Press radar card must provide borderColor", style.borderColor)
                if (isSelected || isConferenceSelected) {
                    assertNotNull("${palette.key}: Press selected radar card must provide accentBarColor", style.accentBarColor)
                } else {
                    assertNull("${palette.key}: Press unselected radar card must omit accentBarColor", style.accentBarColor)
                }
                assertTrue(
                    "${palette.key}: Press radar card must route borderColor to bottom rule",
                    shouldRouteCardBorderColorToRule(pressLook, useDefaultBorder = true, border = style.border),
                )
                val ruleStyle = resolveThemedCardRuleStyle(
                    look = pressLook,
                    accentBarColor = style.accentBarColor,
                    containerColor = pressLook.cardSurface,
                    colorScheme = pressCs,
                    useDefaultBorder = true,
                    border = style.border,
                    borderColor = style.borderColor,
                )
                assertEquals(1.dp, ruleStyle.bottomRuleWidth)
                assertTrue(
                    "${palette.key}: Press radar bottom rule must meet WCAG AA chrome contrast >= 3.0:1",
                    ColorContrast.contrastRatio(ruleStyle.ruleColor, pressCs.surface) >= ColorContrast.WCAG_AA_CHROME,
                )
            }
        }

        val palette = Palettes.ALL.first()
        val boxCs = buildLinkpointColorScheme(palette, boxPack)
        val boxLook = LookResolver.resolve(boxPack, boxCs, buildLinkpointExtraColors(palette, boxPack))

        val boxedUnselected = resolveRadarCardBorderStyle(boxLook, boxCs, isSelected = false)
        assertNotNull("Boxed unselected radar card must keep 4-sided border", boxedUnselected.border)
        assertEquals(boxLook.cardBorder, boxedUnselected.border)
        assertEquals(1.dp, boxedUnselected.border!!.width)
        assertNull(boxedUnselected.borderColor)
        assertNull(boxedUnselected.accentBarColor)
        assertFalse(shouldRouteCardBorderColorToRule(boxLook, useDefaultBorder = true, border = boxedUnselected.border))

        val boxedSelected = resolveRadarCardBorderStyle(boxLook, boxCs, isSelected = true)
        assertNotNull("Boxed selected radar card must keep 4-sided border", boxedSelected.border)
        assertEquals(boxLook.emphasisBorderWidth(), boxedSelected.border!!.width)
        val boxedRule = resolveThemedCardRuleStyle(
            look = boxLook,
            accentBarColor = boxedSelected.accentBarColor,
            containerColor = boxLook.cardSurface,
            colorScheme = boxCs,
            useDefaultBorder = true,
            border = boxedSelected.border,
            borderColor = boxedSelected.borderColor,
        )
        assertEquals(0.dp, boxedRule.bottomRuleWidth)

        val hcBoxCs = buildLinkpointColorScheme(palette, boxPack, highContrast = true)
        val hcBoxLook = LookResolver.resolve(
            boxPack,
            hcBoxCs,
            buildLinkpointExtraColors(palette, boxPack, highContrast = true),
            highContrast = true,
        )
        val hcUnselected = resolveRadarCardBorderStyle(hcBoxLook, hcBoxCs, isSelected = false)
        val hcSelected = resolveRadarCardBorderStyle(hcBoxLook, hcBoxCs, isSelected = true)
        val hcUnselectedBorder = requireNotNull(hcUnselected.border) {
            "High Contrast unselected boxed radar card must keep 4-sided border"
        }
        val hcSelectedBorder = requireNotNull(hcSelected.border) {
            "High Contrast selected boxed radar card must keep 4-sided border"
        }
        assertEquals(hcBoxLook.cardBorder, hcUnselectedBorder)
        assertEquals(2.dp, hcUnselectedBorder.width)
        assertTrue(
            "High Contrast selected radar card border must be strictly thicker than unselected 2.dp border",
            hcSelectedBorder.width > hcUnselectedBorder.width,
        )
    }

    @Test
    fun pressRadarScreenRendersNearbyAvatarRowCleanly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, SELF_ID)
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(
                    id = PEER_ID,
                    name = "Elena Vance",
                    x = 132,
                    y = 128,
                    z = 25,
                    distance = 8.0,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_PEOPLE, "radar")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    RadarScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Elena Vance").assertIsDisplayed()
    }

    @Test
    fun metroNotificationCardsUseBorderlessTonalFillsSemanticAccentBarAndTransparentInactiveBar() {
        val metroLightPack = metroPack.copy(useVoidBackground = false)
        val cases = Palettes.ALL.map { it to metroPack } +
            Palettes.ALL.filter { it.light }.map { it to metroLightPack }

        for ((palette, pack) in cases) {
            val label = "${palette.key}/${if (pack.useVoidBackground) "void" else "light"}"
            val cs = buildLinkpointColorScheme(palette, pack)
            val look = LookResolver.resolve(pack, cs, buildLinkpointExtraColors(palette, pack))

            assertEquals("$label: expected CardStyle.FLAT", CardStyle.FLAT, look.look.card)
            assertNull("$label: expected null default cardBorder", look.cardBorder)
            assertEquals("$label: expected 4dp cardAccentBarWidth", 4.dp, look.cardAccentBarWidth)

            val accentedStates = listOf(
                Triple(true, false, NotificationAlertSeverity.INFO),
                Triple(true, false, NotificationAlertSeverity.WARNING),
                Triple(true, false, NotificationAlertSeverity.CRITICAL),
                Triple(true, true, NotificationAlertSeverity.CRITICAL),
                Triple(true, false, null),
            )
            for ((isUnread, isCaution, severity) in accentedStates) {
                val style = resolveNotificationCardSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    isActive = true,
                    isUnread = isUnread,
                    isCautionCard = isCaution,
                    alertSeverity = severity,
                )
                assertNotEquals("$label: Metro notification must keep opaque tonal fill", Color.Transparent, style.containerColor)
                assertNull("$label: Metro notification must omit 4-sided border", style.border)
                val accent = requireNotNull(style.accentBarColor) {
                    "$label: Metro active/unread/severity notification must provide explicit accentBarColor"
                }
                assertNotEquals("$label: Metro semantic accentBarColor must not be transparent", Color.Transparent, accent)
                assertTrue(
                    "$label: Metro notification accent bar must meet WCAG AA chrome contrast against background",
                    ColorContrast.contrastRatio(accent, cs.background) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$label: Metro notification accent bar must meet WCAG AA chrome contrast against card fill",
                    ColorContrast.contrastRatio(
                        accent,
                        ColorContrast.compositeOver(style.containerColor, cs.background),
                    ) >= ColorContrast.WCAG_AA_CHROME,
                )
            }

            val inactiveUnread = resolveNotificationCardSurfaceStyle(
                look = look,
                colorScheme = cs,
                isActive = false,
                isUnread = true,
                isCautionCard = false,
                alertSeverity = NotificationAlertSeverity.WARNING,
            )
            assertEquals("$label: Metro inactive card must use surfaceContainerLow", cs.surfaceContainerLow, inactiveUnread.containerColor)
            assertNull("$label: Metro inactive unread card must omit 4-sided border", inactiveUnread.border)
            val inactiveUnreadAccent = requireNotNull(inactiveUnread.accentBarColor)
            assertNotEquals(Color.Transparent, inactiveUnreadAccent)
            assertTrue(
                "$label: Metro inactive unread accent bar must meet WCAG AA chrome contrast against background",
                ColorContrast.contrastRatio(inactiveUnreadAccent, cs.background) >= ColorContrast.WCAG_AA_CHROME,
            )

            val neutralStates = listOf(
                Triple(true, false, null),
                Triple(false, false, null),
                Triple(false, false, NotificationAlertSeverity.WARNING),
                Triple(false, false, NotificationAlertSeverity.CRITICAL),
            )
            for ((isActive, isUnread, severity) in neutralStates) {
                val style = resolveNotificationCardSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    isActive = isActive,
                    isUnread = isUnread,
                    isCautionCard = false,
                    alertSeverity = severity,
                )
                assertNotEquals("$label: Metro neutral notification must keep opaque fill", Color.Transparent, style.containerColor)
                assertNull("$label: Metro neutral notification must omit 4-sided border", style.border)
                assertEquals(
                    "$label: Metro neutral/inactive read notification must return Color.Transparent (not null) to suppress default primary bar",
                    Color.Transparent,
                    style.accentBarColor,
                )
            }
        }
    }

    @Test
    fun metroNoticesScreenSuppressesDuplicateInnerSeverityBarWhileMarkingUnreadOnClick() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, SELF_ID)
        val activeNoticeId = "metro-notice-1"
        val inactiveAlertId = "metro-alert-2"
        setSessionFlow(
            host.session,
            "_notifications",
            listOf(
                NotificationRecord(
                    id = activeNoticeId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.GROUP_NOTICE,
                    title = "Metro Dispatch",
                    subtitle = "Transit Guild",
                    body = "Platform update at 20:00 SLT.",
                    timestampMs = 1_700_000_000_000L,
                    status = NotificationStatus.UNREAD,
                ),
                NotificationRecord(
                    id = inactiveAlertId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Past Region Notice",
                    subtitle = "Mainland",
                    body = "Restart completed.",
                    timestampMs = 1_700_000_030_000L,
                    status = NotificationStatus.RESOLVED,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                NotificationCenterDrawer(
                    host = host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("notification_card_group_notice").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_card_simulator_alert").assertIsDisplayed()
        composeRule.onNodeWithTag("notification_severity_accent_$activeNoticeId", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("notification_severity_accent_$inactiveAlertId", useUnmergedTree = true).assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("notification_card_group_notice").performClick()
        composeRule.waitForIdle()
        val updatedNotice = host.session.notifications.value.first { it.id == activeNoticeId }
        assertEquals(NotificationStatus.READ, updatedNotice.status)
    }

    @Test
    fun metroRadarCardsUseBorderlessAccentBarForSelectionAndTransparentWhenUnselected() {
        val metroLightPack = metroPack.copy(useVoidBackground = false)
        val cases = Palettes.ALL.map { it to metroPack } +
            Palettes.ALL.filter { it.light }.map { it to metroLightPack }

        for ((palette, pack) in cases) {
            val label = "${palette.key}/${if (pack.useVoidBackground) "void" else "light"}"
            val cs = buildLinkpointColorScheme(palette, pack)
            val look = LookResolver.resolve(pack, cs, buildLinkpointExtraColors(palette, pack))

            assertEquals("$label: expected CardStyle.FLAT", CardStyle.FLAT, look.look.card)

            val unselected = resolveRadarCardBorderStyle(
                look = look,
                colorScheme = cs,
                isSelected = false,
                isConferenceSelected = false,
            )
            assertNull("$label: Metro unselected radar card must omit 4-sided border", unselected.border)
            assertNull("$label: Metro unselected radar card must omit borderColor", unselected.borderColor)
            assertEquals(
                "$label: Metro unselected radar card must return Color.Transparent (not null) to suppress default primary bar",
                Color.Transparent,
                unselected.accentBarColor,
            )

            for ((isSelected, isConferenceSelected) in listOf(true to false, false to true, true to true)) {
                val selected = resolveRadarCardBorderStyle(
                    look = look,
                    colorScheme = cs,
                    isSelected = isSelected,
                    isConferenceSelected = isConferenceSelected,
                )
                assertNull("$label: Metro selected radar card must omit 4-sided border", selected.border)
                assertNull("$label: Metro selected radar card must omit borderColor", selected.borderColor)
                val accent = requireNotNull(selected.accentBarColor) {
                    "$label: Metro selected radar card must provide explicit accentBarColor"
                }
                assertNotEquals("$label: Metro selected radar accentBarColor must not be transparent", Color.Transparent, accent)
                assertTrue(
                    "$label: Metro selected radar accent bar must meet WCAG AA chrome contrast against background",
                    ColorContrast.contrastRatio(accent, cs.background) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "$label: Metro selected radar accent bar must meet WCAG AA chrome contrast against card surface",
                    ColorContrast.contrastRatio(
                        accent,
                        ColorContrast.compositeOver(look.cardSurface, cs.background),
                    ) >= ColorContrast.WCAG_AA_CHROME,
                )
            }
        }
    }

    @Test
    fun metroRadarScreenRendersNearbyAvatarRowCleanly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, SELF_ID)
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(
                    id = PEER_ID,
                    name = "Elena Vance",
                    x = 132,
                    y = 128,
                    z = 25,
                    distance = 8.0,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_PEOPLE, "radar")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    RadarScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Elena Vance").assertIsDisplayed()
    }

    @Test
    fun profileGroupsCardRendersPlainLabelsOnPressAndBadgesWhenChipsEnabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, SELF_ID)
        setSessionFlow(
            host.session,
            "_groups",
            listOf(
                GroupInfo(
                    id = GROUP_ID,
                    name = "Press Editorial Guild",
                    acceptNotices = true,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_PROFILE, "2nd_life")

        var activePack by mutableStateOf(pressPack)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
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
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("profile_group_label_0", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("profile_group_badge_0", useUnmergedTree = true).assertDoesNotExist()

        composeRule.runOnIdle { activePack = boxPack }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("profile_group_badge_0", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("profile_group_label_0", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun pressNotificationCardAlignsFlushHorizontallyAndDefaultKeepsCardPadding() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, SELF_ID)
        val alertId = "press-flush-alert-1"
        setSessionFlow(
            host.session,
            "_notifications",
            listOf(
                NotificationRecord(
                    id = alertId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Region Notice",
                    body = "Flush alignment verification.",
                    timestampMs = 1_700_000_000_000L,
                    status = NotificationStatus.UNREAD,
                ),
            ),
        )

        var activePack by mutableStateOf(pressPack)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                NotificationCenterDrawer(
                    host = host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val pressCard = composeRule.onNodeWithTag("notification_card_simulator_alert").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressAccent = composeRule.onNodeWithTag("notification_severity_accent_$alertId", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Press notification card content flush (0dp inset), cardLeft=${pressCard.left.value} contentLeft=${pressAccent.left.value}",
            abs(pressAccent.left.value - pressCard.left.value) <= 1f,
        )

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultCard = composeRule.onNodeWithTag("notification_card_simulator_alert").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultAccent = composeRule.onNodeWithTag("notification_severity_accent_$alertId", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Default notification card to retain horizontal cardPadding, inset=${defaultAccent.left.value - defaultCard.left.value} dp",
            (defaultAccent.left.value - defaultCard.left.value) >= 7f,
        )
    }

    @Test
    fun pressPeopleSearchRowAlignsFlushHorizontallyAndDefaultKeepsCardPadding() {
        val person = DirPeopleResult(
            agentId = PEER_ID,
            firstName = "Elena",
            lastName = "Vance",
            online = true,
        )

        var activePack by mutableStateOf(pressPack)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                PeopleSearchResultRow(
                    person = person,
                    relationship = PeopleSearchRelationship.NONE,
                    isConnected = true,
                    statusLabel = "Online",
                    friendBadgeLabel = "Friend",
                    offeredBadgeLabel = "Offered",
                    addFriendLabel = "Add Friend",
                    imLabel = "IM",
                    profileLabel = "Profile",
                    onAddFriend = {},
                    onOpenIm = {},
                    onOpenProfile = {},
                )
            }
        }
        composeRule.waitForIdle()

        val pressRow = composeRule.onNodeWithTag("grid_search_people_row_$PEER_ID").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressAvatar = composeRule.onNodeWithTag("grid_search_people_avatar_$PEER_ID", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Press people search card content flush (0dp inset), rowLeft=${pressRow.left.value} avatarLeft=${pressAvatar.left.value}",
            abs(pressAvatar.left.value - pressRow.left.value) <= 1f,
        )

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultRow = composeRule.onNodeWithTag("grid_search_people_row_$PEER_ID").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultAvatar = composeRule.onNodeWithTag("grid_search_people_avatar_$PEER_ID", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Default people search card to retain horizontal cardPadding, inset=${defaultAvatar.left.value - defaultRow.left.value} dp",
            (defaultAvatar.left.value - defaultRow.left.value) >= 7f,
        )
    }

    @Test
    fun pressGriefGuardPanicCardIsFlushWhenInactiveAndPaddedWhenActive() {
        var panicActive by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                GriefGuardQuarantineTraySheet(
                    griefGuardState = GriefGuardState(),
                    panicShield = GriefPanicShieldState(active = panicActive),
                    onSetPanicShieldActive = {},
                    onRestoreIncident = {},
                    onPromotePermanent = {},
                    onReportAbuse = {},
                )
            }
        }
        composeRule.waitForIdle()

        val trayBounds = composeRule.onNodeWithTag("grief_guard_quarantine_tray").assertIsDisplayed().getUnclippedBoundsInRoot()
        val inactiveSwitch = composeRule.onNodeWithTag("grief_guard_tray_panic_switch").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected inactive Press panic card flush (0dp inset), trayLeft=${trayBounds.left.value} switchLeft=${inactiveSwitch.left.value}",
            abs(inactiveSwitch.left.value - trayBounds.left.value) <= 1f,
        )

        composeRule.runOnIdle { panicActive = true }
        composeRule.waitForIdle()

        val activeSwitch = composeRule.onNodeWithTag("grief_guard_tray_panic_switch").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected active opaque Press error panic card to retain horizontal padding, inset=${activeSwitch.left.value - trayBounds.left.value} dp",
            (activeSwitch.left.value - trayBounds.left.value) >= 7f,
        )
    }

    @Test
    fun pressProfileHeroHeaderUsesEditorialMastheadTitleStyle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PROFILE, "2nd_life")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ProfileScreen(
                        host = app.host,
                        selfIdOverride = SELF_ID,
                        loadProfile = {
                            AvatarProfile(
                                id = SELF_ID,
                                about = "Editorial profile bio.",
                                bornOn = "04/12/2018",
                                partnerId = null,
                                profileUrl = "",
                                flags = 0L,
                            )
                        },
                        loadPicks = { emptyList() },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val nameNode = composeRule.onNodeWithTag("profile_display_name")
        val _ = nameNode.assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        val action = nameNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        assertTrue("Expected GetTextLayoutResult on profile_display_name", action.action?.invoke(layouts) == true)
        assertTrue("Expected at least one TextLayoutResult", layouts.isNotEmpty())
        val resolvedStyle = layouts.first().layoutInput.style
        assertEquals(pressPack.bodyFontFamily, resolvedStyle.fontFamily)
        assertEquals((-0.25f).sp, resolvedStyle.letterSpacing)
        assertEquals((resolvedStyle.fontSize.value * 1.12f).sp, resolvedStyle.lineHeight)
    }

    @Test
    fun nonEditorialProfileHeroHeaderPreservesTitleLargeDisplayFont() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PROFILE, "2nd_life")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ProfileScreen(
                        host = app.host,
                        selfIdOverride = SELF_ID,
                        loadProfile = {
                            AvatarProfile(
                                id = SELF_ID,
                                about = "Default profile bio.",
                                bornOn = "04/12/2018",
                                partnerId = null,
                                profileUrl = "",
                                flags = 0L,
                            )
                        },
                        loadPicks = { emptyList() },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val nameNode = composeRule.onNodeWithTag("profile_display_name")
        val _ = nameNode.assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        val action = nameNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        assertTrue("Expected GetTextLayoutResult on profile_display_name", action.action?.invoke(layouts) == true)
        assertTrue("Expected at least one TextLayoutResult", layouts.isNotEmpty())
        val resolvedStyle = layouts.first().layoutInput.style
        assertEquals(LayoutPacks.DEFAULT.displayFontFamily, resolvedStyle.fontFamily)
        assertNotEquals((-0.25f).sp, resolvedStyle.letterSpacing)
    }

    @Test
    fun pressNotecardReaderEmbeddedItemsHeaderHasHeadingSemanticsAndDoubleEditorialChrome() {
        val palette = Palettes.ALL.first()
        val look = LookResolver.resolve(
            pressPack,
            buildLinkpointColorScheme(palette, pressPack),
            buildLinkpointExtraColors(palette, pressPack),
        )
        assertEquals(SectionTitleDividerKind.DOUBLE_EDITORIAL, look.sectionTitleChrome.dividerKind)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = pressPack) {
                NotecardReaderBottomSheet(
                    notecardKey = "press-note-heading",
                    title = "Editorial Dispatch",
                    loading = false,
                    error = null,
                    body = "Body text.",
                    embeddedItems = listOf(
                        NotecardEmbeddedItem(
                            extCharIndex = 0,
                            itemId = ITEM_ID,
                            name = "Salon Landmark",
                            assetType = 3,
                            invType = 3,
                        ),
                        NotecardEmbeddedItem(
                            extCharIndex = 1,
                            itemId = SECOND_ITEM_ID,
                            name = "Archival Texture",
                            assetType = 0,
                            invType = 0,
                        ),
                    ),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("notecard_embedded_items_header")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Embedded Items (2)")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        val _ = composeRule.onNodeWithTag("notecard_copy_all_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun pressNotecardEditorAttachmentsHeaderHasHeadingSemanticsAndPreservesTouchTarget() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val item = InventoryItem(
            id = ITEM_ID,
            parentId = SECOND_ITEM_ID,
            assetId = GROUP_ID,
            name = "Editorial Draft",
            description = "",
            assetType = 7,
            invType = 7,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                NotecardEditorDialog(
                    host = app.host,
                    mode = NotecardEditMode.Edit(
                        item = item,
                        initialText = "Draft body",
                        embeddedItems = listOf(
                            NotecardEmbeddedItem(
                                extCharIndex = 0,
                                itemId = ITEM_ID,
                                name = "Salon Landmark",
                                assetType = 3,
                                invType = 3,
                            ),
                        ),
                    ),
                    onSaved = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("notecard_editor_attachments_header")
            .assertIsDisplayed()
            .assertTextContains("Embedded Items (1)")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        val _ = composeRule.onNodeWithTag("notecard_editor_attach_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    private companion object {
        val SELF_ID: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val PEER_ID: UUID = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val ITEM_ID: UUID = UUID.fromString("33333333-4444-5555-6666-777777777777")
        val SECOND_ITEM_ID: UUID = UUID.fromString("33333333-4444-5555-6666-777777777778")
        val GROUP_ID: UUID = UUID.fromString("44444444-5555-6666-7777-888888888888")
        val CONF_ID: UUID = UUID.fromString("55555555-6666-7777-8888-999999999999")
    }
}
