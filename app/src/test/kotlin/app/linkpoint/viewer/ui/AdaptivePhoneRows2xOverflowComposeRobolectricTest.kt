package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.DirPlaceResult
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveActionBarDefaults
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp")
class AdaptivePhoneRows2xOverflowComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val viewportWidth: Dp = 360.dp
    private val testedFontScales = listOf(1.0f, 1.5f, 2.0f)

    private fun rectsOverlap(a: DpRect, b: DpRect): Boolean {
        val horizontalOverlap = a.left < b.right && b.left < a.right
        val verticalOverlap = a.top < b.bottom && b.top < a.bottom
        return horizontalOverlap && verticalOverlap
    }

    private fun assertWithinViewport(
        label: String,
        bounds: DpRect,
        fontScale: Float,
    ) {
        assertTrue(
            "Expected $label left >= 0.dp at fontScale=$fontScale, actual=${bounds.left} ($bounds)",
            bounds.left >= -1.dp,
        )
        assertTrue(
            "Expected $label right <= $viewportWidth at fontScale=$fontScale, actual=${bounds.right} ($bounds)",
            bounds.right <= viewportWidth + 1.dp,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID?) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    @Test
    fun notificationHubSummaryBannerActionsStayWithin360dpAcrossFontScales() {
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                        NotificationHubSummaryBanner(
                            unreadCount = 3,
                            totalCount = 7,
                            hasClearableNotifications = true,
                            doNotDisturb = false,
                            showHubHeader = true,
                            onMarkAllRead = {},
                            onClearRead = {},
                            onToggleDoNotDisturb = {},
                        )
                    }
                }
            }
        }

        for (scale in testedFontScales) {
            composeRule.runOnIdle { activeFontScale = scale }
            composeRule.waitForIdle()

            val unreadCountNode = composeRule.onNodeWithTag("notices_unread_count")
            val totalCountNode = composeRule.onNodeWithTag("notices_total_count")
            val markAllRead = composeRule.onNodeWithTag("notification_mark_all_read")
            val clearRead = composeRule.onNodeWithTag("notification_clear_read")

            val _ = unreadCountNode.assertIsDisplayed()
            val _ = totalCountNode.assertIsDisplayed()
            val _ = markAllRead.assertIsDisplayed().assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
            val _ = clearRead.assertIsDisplayed().assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)

            val unreadBounds = unreadCountNode.getUnclippedBoundsInRoot()
            val totalBounds = totalCountNode.getUnclippedBoundsInRoot()
            val markBounds = markAllRead.getUnclippedBoundsInRoot()
            val clearBounds = clearRead.getUnclippedBoundsInRoot()

            assertTrue(
                "Expected notices_total_count width > 0.dp at fontScale=$scale, actual=${totalBounds.width}",
                totalBounds.width > 0.dp,
            )
            assertWithinViewport("notices_unread_count", unreadBounds, scale)
            assertWithinViewport("notices_total_count", totalBounds, scale)
            assertFalse(
                "Expected notices_unread_count and notices_total_count not to overlap at fontScale=$scale " +
                    "(unread=$unreadBounds, total=$totalBounds)",
                rectsOverlap(unreadBounds, totalBounds),
            )
            assertWithinViewport("notification_mark_all_read", markBounds, scale)
            assertWithinViewport("notification_clear_read", clearBounds, scale)
            assertFalse(
                "Expected notification_mark_all_read and notification_clear_read not to overlap at fontScale=$scale " +
                    "(mark=$markBounds, clear=$clearBounds)",
                rectsOverlap(markBounds, clearBounds),
            )
        }
    }

    @Test
    fun chatImInboxHeaderNewMessageButtonStaysWithin360dpAcrossFontScales() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val sessionId = Messages.imSessionId(selfId, peerId)
        var activeFontScale by mutableFloatStateOf(1.0f)

        try {
            setSessionSelfId(host.session, selfId)
            setSessionFlow(
                host.session,
                "_chat",
                listOf(
                    ChatEntry(
                        id = 1L,
                        kind = ChatKind.IM,
                        fromId = peerId,
                        fromName = "Alice Resident",
                        text = "Hello from compact phone",
                        sessionId = sessionId,
                        outgoing = false,
                        timestampMs = 1_000L,
                    ),
                ),
            )
            host.imTarget.value = null
            host.groupTarget.value = null
            host.conferenceTarget.value = null
            host.chatTabTarget.value = null
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        ChatScreen(host)
                    }
                }
            }

            for (scale in testedFontScales) {
                composeRule.runOnIdle { activeFontScale = scale }
                composeRule.waitForIdle()

                val newMessageBtn = composeRule.onNodeWithTag("im_inbox_new_message_button")
                val _ = newMessageBtn
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                val bounds = newMessageBtn.getUnclippedBoundsInRoot()
                assertWithinViewport("im_inbox_new_message_button", bounds, scale)
            }
        } finally {
            setSessionFlow(host.session, "_chat", emptyList<ChatEntry>())
            setSessionSelfId(host.session, null)
            host.subViews.reset()
        }
    }

    @Test
    fun gridSearchPaginationBarReflowsWithin360dpAcrossFontScales() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var activeFontScale by mutableFloatStateOf(1.0f)

        try {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
            setSessionFlow(
                host.session,
                "_gridSearch",
                GridSearchState(
                    tab = GridSearchTab.PLACES,
                    queryStart = 100,
                    hasMore = true,
                    places = listOf(
                        DirPlaceResult(
                            parcelId = UUID.randomUUID(),
                            name = "Caledon Oxbridge University",
                            forSale = false,
                            auction = false,
                            dwell = 4820f,
                        ),
                    ),
                ),
            )

            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        GridSearchScreen(host)
                    }
                }
            }

            for (scale in testedFontScales) {
                composeRule.runOnIdle { activeFontScale = scale }
                composeRule.waitForIdle()

                val prevBtn = composeRule.onNodeWithTag("grid_search_prev_page")
                val pageLabel = composeRule.onNodeWithTag("grid_search_page_label")
                val nextBtn = composeRule.onNodeWithTag("grid_search_next_page")

                val _ = prevBtn.performScrollTo()
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                val _ = pageLabel.performScrollTo().assertIsDisplayed()
                val _ = nextBtn.performScrollTo()
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)

                val prevBounds = prevBtn.getUnclippedBoundsInRoot()
                val labelBounds = pageLabel.getUnclippedBoundsInRoot()
                val nextBounds = nextBtn.getUnclippedBoundsInRoot()

                assertWithinViewport("grid_search_prev_page", prevBounds, scale)
                assertWithinViewport("grid_search_page_label", labelBounds, scale)
                assertWithinViewport("grid_search_next_page", nextBounds, scale)
                assertFalse(
                    "Expected prev and page label not to overlap at fontScale=$scale",
                    rectsOverlap(prevBounds, labelBounds),
                )
                assertFalse(
                    "Expected page label and next not to overlap at fontScale=$scale",
                    rectsOverlap(labelBounds, nextBounds),
                )
                assertFalse(
                    "Expected prev and next not to overlap at fontScale=$scale",
                    rectsOverlap(prevBounds, nextBounds),
                )
            }
        } finally {
            setSessionFlow(host.session, "_gridSearch", GridSearchState())
            host.subViews.reset()
        }
    }

    @Test
    fun cacheLimitInputStacksFullWidthAboveUnitChipsAndApplyAt360dpAcrossFontScales() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var activeFontScale by mutableFloatStateOf(1.0f)

        try {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CACHE, "prefs")

            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
                    LocalReduceMotionPreference provides true,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        CacheScreen(host = host)
                    }
                }
            }

            for (scale in testedFontScales) {
                composeRule.runOnIdle { activeFontScale = scale }
                composeRule.waitForIdle()

                val inputNode = composeRule.onNodeWithTag("settings_cache_limit_input")
                val gbChip = composeRule.onNodeWithTag("settings_cache_unit_gb")
                val mbChip = composeRule.onNodeWithTag("settings_cache_unit_mb")
                val applyBtn = composeRule.onNodeWithTag("settings_cache_limit_apply")

                val _ = inputNode.performScrollTo().assertIsDisplayed()
                val _ = gbChip.performScrollTo()
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                val _ = mbChip.performScrollTo()
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                val _ = applyBtn.performScrollTo()
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)

                val inputBounds = inputNode.getUnclippedBoundsInRoot()
                val gbBounds = gbChip.getUnclippedBoundsInRoot()
                val mbBounds = mbChip.getUnclippedBoundsInRoot()
                val applyBounds = applyBtn.getUnclippedBoundsInRoot()

                assertWithinViewport("settings_cache_limit_input", inputBounds, scale)
                assertWithinViewport("settings_cache_unit_gb", gbBounds, scale)
                assertWithinViewport("settings_cache_unit_mb", mbBounds, scale)
                assertWithinViewport("settings_cache_limit_apply", applyBounds, scale)

                assertTrue(
                    "Expected settings_cache_limit_input width >= ${AdaptiveActionBarDefaults.MIN_COMPOSER_INPUT_WIDTH} " +
                        "at fontScale=$scale, actual=${inputBounds.width}",
                    inputBounds.width >= AdaptiveActionBarDefaults.MIN_COMPOSER_INPUT_WIDTH,
                )
                assertTrue(
                    "Expected GB chip to stack below cache limit input at fontScale=$scale " +
                        "(gb.top=${gbBounds.top}, input.bottom=${inputBounds.bottom})",
                    gbBounds.top >= inputBounds.bottom - 1.dp,
                )
                assertTrue(
                    "Expected MB chip to stack below cache limit input at fontScale=$scale " +
                        "(mb.top=${mbBounds.top}, input.bottom=${inputBounds.bottom})",
                    mbBounds.top >= inputBounds.bottom - 1.dp,
                )
                assertTrue(
                    "Expected Apply button to stack below cache limit input at fontScale=$scale " +
                        "(apply.top=${applyBounds.top}, input.bottom=${inputBounds.bottom})",
                    applyBounds.top >= inputBounds.bottom - 1.dp,
                )
                assertFalse(
                    "Expected GB and MB chips not to overlap at fontScale=$scale",
                    rectsOverlap(gbBounds, mbBounds),
                )
                assertFalse(
                    "Expected MB chip and Apply button not to overlap at fontScale=$scale",
                    rectsOverlap(mbBounds, applyBounds),
                )
            }
        } finally {
            host.subViews.reset()
        }
    }

    @Test
    fun translationLanguagePickerKeepsTrailingLanguageCodeInside360dpAcrossFontScales() {
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.byKey("")) {
                    TranslationTargetLanguageSheet(
                        selectedCode = "pt",
                        onSelect = {},
                        onDismiss = {},
                        followsAppLanguage = false,
                        onSelectFollowAppLanguage = {},
                    )
                }
            }
        }

        // Filter to a language with a long display name ("Portuguese") so truncation + trailing code are exercised.
        composeRule.onNodeWithTag("translation_language_search_input").performTextInput("Portuguese")
        composeRule.waitForIdle()

        for (scale in testedFontScales) {
            composeRule.runOnIdle { activeFontScale = scale }
            composeRule.waitForIdle()

            val optionRow = composeRule.onNodeWithTag("translation_lang_option_pt")
            val _ = optionRow
                .assertIsDisplayed()
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
            val rowBounds = optionRow.getUnclippedBoundsInRoot()
            assertWithinViewport("translation_lang_option_pt", rowBounds, scale)

            val codeBadge = composeRule.onNodeWithText("PT", useUnmergedTree = true)
            val _ = codeBadge.assertIsDisplayed()
            val codeBounds = codeBadge.getUnclippedBoundsInRoot()
            assertWithinViewport("translation_lang_code_PT", codeBounds, scale)
        }
    }

    @Test
    fun moreHubSwitchesToSingleColumnAt15xAnd20xAcrossNonMetroLayoutPacks() {
        val nonMetroPacks = LayoutPacks.ALL.filter { it.navChrome != NavChrome.TOP_PIVOT }
        assertTrue("Expected at least 20 non-Metro layout packs", nonMetroPacks.size >= 20)
        for (pack in nonMetroPacks) {
            assertEquals(
                "Expected 2 columns at 360dp / 1.49x for ${pack.key}",
                2,
                moreHubTileColumnsForWidth(360.dp, fontScale = 1.49f),
            )
            assertEquals(
                "Expected 1 column at 360dp / 1.5x for ${pack.key}",
                1,
                moreHubTileColumnsForWidth(360.dp, fontScale = 1.5f),
            )
            assertEquals(
                "Expected 1 column at 360dp / 2.0x for ${pack.key}",
                1,
                moreHubTileColumnsForWidth(360.dp, fontScale = 2.0f),
            )
        }

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var activeFontScale by mutableFloatStateOf(1.0f)
        val representativePack = nonMetroPacks.first()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = representativePack) {
                    Box(Modifier.fillMaxSize()) {
                        MoreScreen(host = host)
                    }
                }
            }
        }

        // At 1.0x on 360dp, the first two tiles in World and Assets render side-by-side in 2 columns.
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_inventory"))
        val inventoryAt1x = composeRule.onNodeWithTag("more_item_inventory").assertIsDisplayed().getUnclippedBoundsInRoot()
        val outfitsAt1x = composeRule.onNodeWithTag("more_item_outfits").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertWithinViewport("more_item_inventory", inventoryAt1x, 1.0f)
        assertWithinViewport("more_item_outfits", outfitsAt1x, 1.0f)
        assertTrue(
            "Expected 2-column side-by-side placement at 1.0x (inventory=$inventoryAt1x, outfits=$outfitsAt1x)",
            outfitsAt1x.left >= inventoryAt1x.right - 1.dp,
        )

        // At 1.5x and 2.0x on 360dp, tiles collapse to a single full-width column.
        for (scale in listOf(1.5f, 2.0f)) {
            composeRule.runOnIdle { activeFontScale = scale }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_inventory"))
            val inventoryBounds = composeRule.onNodeWithTag("more_item_inventory")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_outfits"))
            val outfitsBounds = composeRule.onNodeWithTag("more_item_outfits")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()

            assertWithinViewport("more_item_inventory", inventoryBounds, scale)
            assertWithinViewport("more_item_outfits", outfitsBounds, scale)
            assertTrue(
                "Expected single-column vertical stacking at fontScale=$scale " +
                    "(outfits.top=${outfitsBounds.top}, inventory.bottom=${inventoryBounds.bottom})",
                outfitsBounds.top >= inventoryBounds.bottom - 1.dp,
            )
        }
    }

    @Test
    fun linkpointStateBlockNonScrollableWrapsTextWithoutOverflowAcrossFontScales() {
        var activeFontScale by mutableFloatStateOf(1.0f)
        val message = "No social or actionable notices"

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                        LinkpointStateBlock(
                            message = message,
                            actionLabel = "View System alerts",
                            onAction = {},
                            scrollable = false,
                        )
                    }
                }
            }
        }

        for (scale in testedFontScales) {
            composeRule.runOnIdle { activeFontScale = scale }
            composeRule.waitForIdle()

            val messageNode = composeRule.onNodeWithText(message)
            val _ = messageNode.assertIsDisplayed()
            val messageSemantics = messageNode.fetchSemanticsNode()
            val layoutResults = mutableListOf<TextLayoutResult>()
            val getTextLayout = messageSemantics.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            assertTrue("Expected text layout result for state block message", getTextLayout != null)
            val _ = getTextLayout?.invoke(layoutResults)
            assertTrue("Expected at least one TextLayoutResult", layoutResults.isNotEmpty())
            assertFalse(
                "Expected no visual text overflow on LinkpointStateBlock message at fontScale=$scale",
                layoutResults.any { it.hasVisualOverflow },
            )

            val ctaNode = composeRule.onNodeWithTag("linkpoint_state_block_primary_cta")
            val _ = ctaNode
                .assertIsDisplayed()
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
            val ctaBounds = ctaNode.getUnclippedBoundsInRoot()
            assertWithinViewport("linkpoint_state_block_primary_cta", ctaBounds, scale)
        }
    }

    @Test
    fun externalTeleportConfirmDialogActionRowStacksWithoutClippingAt2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        RuntimeEnvironment.setFontScale(2.0f)
        try {
            host.pendingTeleportPrompt.value = SlurlDestination(region = "Ahern", x = 128, y = 128, z = 25)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ExternalTeleportConfirmDialog(host = host)
                }
            }
            composeRule.waitForIdle()

            val openMap = composeRule.onNodeWithTag("external_teleport_open_map")
            val saveRecent = composeRule.onNodeWithTag("external_teleport_save_recent")
            val _ = openMap.assertIsDisplayed().assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
            val _ = saveRecent.assertIsDisplayed().assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)

            val openMapBounds = openMap.getUnclippedBoundsInRoot()
            val saveRecentBounds = saveRecent.getUnclippedBoundsInRoot()
            assertTrue("Expected non-zero width for external_teleport_open_map at 2.0f", openMapBounds.width > 0.dp)
            assertTrue("Expected non-zero width for external_teleport_save_recent at 2.0f", saveRecentBounds.width > 0.dp)
            assertWithinViewport("external_teleport_open_map", openMapBounds, 2.0f)
            assertWithinViewport("external_teleport_save_recent", saveRecentBounds, 2.0f)
            assertFalse(
                "Expected modal action buttons not to overlap at fontScale=2.0 ($openMapBounds vs $saveRecentBounds)",
                rectsOverlap(openMapBounds, saveRecentBounds),
            )
            assertTrue(
                "Expected vertical stacking at fontScale=2.0 " +
                    "(saveRecent.top=${saveRecentBounds.top}, openMap.bottom=${openMapBounds.bottom})",
                saveRecentBounds.top >= openMapBounds.bottom - 1.dp,
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
            host.pendingTeleportPrompt.value = null
        }
    }

    @Test
    fun groupActiveRoleCardActionRowStacksWithoutClippingAt2xFontScale() {
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                        GroupActiveRoleCard(
                            activeRoleTitle = "Officers",
                            roleCount = 3,
                            canSendNotices = true,
                            canInvite = true,
                            onPostNotice = {},
                            onInviteMember = {},
                        )
                    }
                }
            }
        }

        for (scale in testedFontScales) {
            composeRule.runOnIdle { activeFontScale = scale }
            composeRule.waitForIdle()

            val postNotice = composeRule.onNodeWithTag("group_card_post_notice")
            val inviteMember = composeRule.onNodeWithTag("group_card_invite_member")
            val _ = postNotice.assertIsDisplayed().assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
            val _ = inviteMember.assertIsDisplayed().assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)

            val postBounds = postNotice.getUnclippedBoundsInRoot()
            val inviteBounds = inviteMember.getUnclippedBoundsInRoot()
            assertTrue("Expected non-zero width for group_card_post_notice at $scale", postBounds.width > 0.dp)
            assertTrue("Expected non-zero width for group_card_invite_member at $scale", inviteBounds.width > 0.dp)
            assertWithinViewport("group_card_post_notice", postBounds, scale)
            assertWithinViewport("group_card_invite_member", inviteBounds, scale)
            assertFalse(
                "Expected GroupActiveRoleCard buttons not to overlap at fontScale=$scale ($postBounds vs $inviteBounds)",
                rectsOverlap(postBounds, inviteBounds),
            )
            if (scale >= AdaptiveActionBarDefaults.COMPACT_FONT_SCALE_THRESHOLD) {
                assertTrue(
                    "Expected vertical stacking at fontScale=$scale " +
                        "(invite.top=${inviteBounds.top}, post.bottom=${postBounds.bottom})",
                    inviteBounds.top >= postBounds.bottom - 1.dp,
                )
            }
        }
    }

    @Test
    fun adaptiveCardActionBarStackedRowsSupportsMixedWeightsAndCustomContentAt2x() {
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                        AdaptiveCardActionBar(
                            actions = listOf(
                                AdaptiveCardButtonAction(
                                    label = "Retry Connection Now",
                                    onClick = {},
                                    variant = ThemedButtonVariant.PRIMARY,
                                    weight = 1f,
                                    testTag = "mixed_row_primary",
                                ),
                                AdaptiveCardButtonAction(
                                    label = "Cancel",
                                    onClick = {},
                                    variant = ThemedButtonVariant.OUTLINED,
                                    weight = null,
                                    testTag = "mixed_row_secondary",
                                    customContent = {
                                        Text(text = "Cancel Recovery")
                                    },
                                ),
                            ),
                            strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                        )
                    }
                }
            }
        }

        for (scale in testedFontScales) {
            composeRule.runOnIdle { activeFontScale = scale }
            composeRule.waitForIdle()

            val primary = composeRule.onNodeWithTag("mixed_row_primary")
            val secondary = composeRule.onNodeWithTag("mixed_row_secondary")
            val _ = primary.assertIsDisplayed().assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
            val _ = secondary.assertIsDisplayed().assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)

            val primaryBounds = primary.getUnclippedBoundsInRoot()
            val secondaryBounds = secondary.getUnclippedBoundsInRoot()
            assertTrue("Expected non-zero width for mixed_row_primary at $scale", primaryBounds.width > 0.dp)
            assertTrue("Expected non-zero width for mixed_row_secondary at $scale", secondaryBounds.width > 0.dp)
            assertWithinViewport("mixed_row_primary", primaryBounds, scale)
            assertWithinViewport("mixed_row_secondary", secondaryBounds, scale)
            assertFalse(
                "Expected mixed-weight buttons not to overlap at fontScale=$scale ($primaryBounds vs $secondaryBounds)",
                rectsOverlap(primaryBounds, secondaryBounds),
            )
            if (scale >= AdaptiveActionBarDefaults.COMPACT_FONT_SCALE_THRESHOLD) {
                assertTrue(
                    "Expected mixed-weight buttons to stack vertically at fontScale=$scale " +
                        "(secondary.top=${secondaryBounds.top}, primary.bottom=${primaryBounds.bottom})",
                    secondaryBounds.top >= primaryBounds.bottom - 1.dp,
                )
            }
        }
    }
}
