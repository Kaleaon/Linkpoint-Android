package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.Friend
import app.linkpoint.viewer.PendingInboundTextShare
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OfflineInventoryItem
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ShoppingWishlistBudgetRollup
import app.linkpoint.viewer.data.ShoppingWishlistItem
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.COMPACT_CHROME_MIN_BODY_HEIGHT_DP
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Foldable `TABLETOP` Robolectric Compose regression suite modeling `704dp x 704dp` and
 * `673dp x 841dp` separating horizontal hinges, with and without IME insets, verifying that
 * [AlphaBodyMapSheet], blank-URL [PlacesDestinationsTabContent], and all six IME-triggered titled
 * modal sheets render and scroll cleanly under `LocalCompactChromeUnifiedScroll` without throwing
 * `IllegalStateException`.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h900dp-port")
class TabletopUnifiedScrollSheetsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private data class TabletopFoldableSpec(
        val label: String,
        val widthDp: Int,
        val heightDp: Int,
        val hingeTopPx: Int,
        val hingeBottomPx: Int,
        val imeHeightDp: Int,
    ) {
        val lowerPaneHeightDp: Int get() = (heightDp - hingeBottomPx).coerceAtLeast(180)
        val imeShrunkPaneHeightDp: Int get() = (lowerPaneHeightDp - imeHeightDp).coerceAtLeast(150)

        fun toPosture(): WindowPostureState = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(
                left = 0,
                top = hingeTopPx,
                right = widthDp,
                bottom = hingeBottomPx,
            ),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
    }

    private val foldable704x704 = TabletopFoldableSpec(
        label = "704x704",
        widthDp = 704,
        heightDp = 704,
        hingeTopPx = 342,
        hingeBottomPx = 362,
        imeHeightDp = 180,
    )

    private val foldable673x841 = TabletopFoldableSpec(
        label = "673x841",
        widthDp = 673,
        heightDp = 841,
        hingeTopPx = 410,
        hingeBottomPx = 431,
        imeHeightDp = 220,
    )

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply {
            isAccessible = true
        }
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun dispatchImeInsets(view: View, imeBottomPx: Int) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottomPx))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Composable
    private fun TabletopHost(
        spec: TabletopFoldableSpec,
        withImeUnifiedScroll: Boolean = false,
        onRootView: ((View) -> Unit)? = null,
        content: @Composable () -> Unit,
    ) {
        val posture = spec.toPosture()
        val paneHeightDp = if (withImeUnifiedScroll) spec.imeShrunkPaneHeightDp else spec.lowerPaneHeightDp
        CompositionLocalProvider(
            LocalWindowPosture provides posture,
            LocalWindowLayoutClass provides classifyWindowLayout(
                widthDp = spec.widthDp.toFloat(),
                heightDp = spec.heightDp.toFloat(),
                posture = posture,
            ),
            LocalReduceMotionPreference provides true,
            LocalCompactChromeUnifiedScroll provides withImeUnifiedScroll,
        ) {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val view = LocalView.current
                onRootView?.invoke(view)
                Box(modifier = Modifier.size(width = spec.widthDp.dp, height = paneHeightDp.dp)) {
                    content()
                }
            }
        }
    }

    @Test
    fun alphaBodyMapSheet_rendersAndTogglesViewsInTabletop704x704WithoutCrash() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        composeRule.setContent {
            TabletopHost(spec = foldable704x704, withImeUnifiedScroll = false) {
                AlphaBodyMapSheet(
                    host = host,
                    onDismiss = {},
                    previewDispatcher = UnconfinedTestDispatcher(),
                    onPushAlphaPreviewMasks = {},
                    onClearAlphaPreviewMasks = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("alpha_body_map_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("alpha_body_map_presets").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("alpha_body_map_view_back").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("alpha_body_map_view_front").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun alphaBodyMapSheet_rendersInTabletop673x841WithUnifiedScrollAndImeInsets() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        var rootView: View? = null
        composeRule.setContent {
            TabletopHost(
                spec = foldable673x841,
                withImeUnifiedScroll = true,
                onRootView = { rootView = it },
            ) {
                AlphaBodyMapSheet(
                    host = host,
                    onDismiss = {},
                    previewDispatcher = UnconfinedTestDispatcher(),
                    onPushAlphaPreviewMasks = {},
                    onClearAlphaPreviewMasks = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            rootView?.let { dispatchImeInsets(it, foldable673x841.imeHeightDp) }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("alpha_body_map_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("alpha_body_map_title").assertIsDisplayed()
    }

    @Test
    fun placesDestinationsEmptyState_rendersInTabletop704x704And673x841WithoutCrash() {
        val host = createHost("tabletop_places_empty_dest_test")
        val openSimGrid = Grid(
            key = "opensim_tabletop_test",
            label = "OpenSim Local",
            loginUrl = "http://localhost:9000/",
        )
        val focusRequester = FocusRequester()

        composeRule.setContent {
            TabletopHost(spec = foldable704x704, withImeUnifiedScroll = false) {
                ThemedToolPanel(
                    title = "Places",
                    scrollableBody = false,
                    compactHeightScrollAdaptive = true,
                    compactMinBodyHeight = COMPACT_CHROME_MIN_BODY_HEIGHT_DP + 160.dp,
                    embeddedInSheet = true,
                    fillHeight = true,
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        PlacesDestinationsTabContent(
                            host = host,
                            activeGrid = openSimGrid,
                            destinationsUrl = "",
                            destinationsExpanded = false,
                            onToggleDestinationsExpanded = {},
                            destinationsReloadNonce = 0,
                            onReloadDestinations = {},
                            slurlFocusRequester = focusRequester,
                            onDismiss = {},
                            isCompactHeight = true,
                            headerContent = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("places_destinations_empty_state").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("places_destinations_empty_open_search").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("places_destinations_empty_focus_slurl").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun inboundShareDestinationSheet_rendersCleanlyUnderTabletopImeUnifiedScroll() {
        val ariaId = UUID.fromString("00000000-0000-4000-8000-000000000101")
        val groupId = UUID.fromString("00000000-0000-4000-8000-000000000102")
        val share = PendingInboundTextShare(
            text = "Meet at Caledon Oxbridge main plaza at 6 PM SLT!",
            sourceAppLabel = "Chrome",
        )
        val conversations = listOf(
            ShareConversationDestination.PrivateIm(
                id = ariaId,
                displayName = "Aria Vance",
                sortTimestampMs = 3_000L,
            ),
            ShareConversationDestination.GroupChat(
                id = groupId,
                displayName = "Builders Brewery",
                sortTimestampMs = 2_000L,
            ),
        )
        var rootView: View? = null

        composeRule.setContent {
            TabletopHost(
                spec = foldable673x841,
                withImeUnifiedScroll = true,
                onRootView = { rootView = it },
            ) {
                InboundShareDestinationSheetContent(
                    share = share,
                    conversations = conversations,
                    onSelectLocalChat = {},
                    onSelectIm = { _, _ -> },
                    onSelectGroup = { _, _ -> },
                    onSaveAsNotecard = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            rootView?.let { dispatchImeInsets(it, foldable673x841.imeHeightDp) }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inbound_share_preview_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inbound_share_dest_im_$ariaId").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun shoppingWishlistDrawer_rendersCleanlyUnderTabletopImeUnifiedScroll() {
        val sampleItems = listOf(
            ShoppingWishlistItem(
                id = "wish-tabletop-1",
                title = "Neon Bomber Jacket",
                category = "Outerwear",
                priceLinden = 450,
                regionName = "Sandbox",
                x = 128,
                y = 128,
                z = 25,
                createdAtMs = 1_000L,
            ),
            ShoppingWishlistItem(
                id = "wish-tabletop-2",
                title = "Holographic Boots",
                category = "Footwear",
                priceLinden = 320,
                regionName = "Sandbox",
                x = 128,
                y = 128,
                z = 25,
                createdAtMs = 2_000L,
            ),
        )
        var rootView: View? = null

        composeRule.setContent {
            TabletopHost(
                spec = foldable704x704,
                withImeUnifiedScroll = true,
                onRootView = { rootView = it },
            ) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Shopping Wishlist",
                    scrollableBody = false,
                    archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                    modifier = Modifier.testTag("shopping_wishlist_drawer"),
                ) {
                    ShoppingWishlistDrawerContent(
                        items = sampleItems,
                        budgetRollup = ShoppingWishlistBudgetRollup(
                            plannedBuyLinden = 770,
                            buyCount = 2,
                        ),
                        onWearDemo = {},
                        onOpenDemoPicker = {},
                        onTeleport = {},
                        onToggleDecision = { _, _ -> },
                        onRemoveItem = {},
                        onLaunchBuyTour = {},
                        onRequestTrashSkipped = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            rootView?.let { dispatchImeInsets(it, foldable704x704.imeHeightDp) }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shopping_wishlist_content").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Neon Bomber Jacket", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun offlineNotecardReaderSheet_rendersCleanlyUnderTabletopImeUnifiedScroll() {
        val notecard = OpenedOfflineNotecard(
            entry = OfflineInventorySearchEntry(
                item = OfflineInventoryItem(
                    id = "00000000-0000-4000-8000-000000000201",
                    parentId = "00000000-0000-4000-8000-000000000200",
                    name = "Welcome Guide",
                    assetType = OfflineInventorySearchEntry.ASSET_TYPE_NOTECARD,
                    description = "Event schedule and landmarks",
                ),
                folderPath = "Notecards/Events",
                inOutfitFolder = false,
                isNotecardCached = true,
            ),
            bodyText = "Welcome to the annual builders expo!\nVisit the main stage at 14:00 SLT.",
            slurls = emptyList(),
        )
        var rootView: View? = null

        composeRule.setContent {
            TabletopHost(
                spec = foldable673x841,
                withImeUnifiedScroll = true,
                onRootView = { rootView = it },
            ) {
                OfflineNotecardReaderSheet(
                    notecard = notecard,
                    onCopyText = { _, _, _ -> },
                    onConnectAndTeleport = {},
                    onSaveAsOutboxDraft = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            rootView?.let { dispatchImeInsets(it, foldable673x841.imeHeightDp) }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_notecard_reader_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_notecard_reader_body").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_notecard_reader_save_draft").assertIsDisplayed()
    }

    @Test
    fun imComposeResidentSheet_rendersAdaptiveListCleanlyUnderTabletopImeUnifiedScroll() {
        val host = createHost("tabletop_im_compose_test")
        val friends = (1..8).map { idx ->
            Friend(
                id = UUID.fromString("00000000-0000-4000-8000-%012d".format(300 + idx)),
                name = "Resident Friend $idx",
                online = idx % 2 == 0,
                rightsGiven = 0,
                rightsHas = 0,
            )
        }
        setSessionFlow(host.session, "_friends", friends)
        var rootView: View? = null

        composeRule.setContent {
            TabletopHost(
                spec = foldable704x704,
                withImeUnifiedScroll = true,
                onRootView = { rootView = it },
            ) {
                ImComposeResidentSheet(
                    host = host,
                    isConnected = true,
                    onDismiss = {},
                    onSelectResident = { _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            rootView?.let { dispatchImeInsets(it, foldable704x704.imeHeightDp) }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("im_compose_resident_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_compose_search_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_compose_resident_list").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Resident Friend 1", substring = true).assertIsDisplayed()
    }

    @Test
    fun translationTargetLanguageSheet_rendersAdaptiveListCleanlyUnderTabletopImeUnifiedScroll() {
        var rootView: View? = null

        composeRule.setContent {
            TabletopHost(
                spec = foldable673x841,
                withImeUnifiedScroll = true,
                onRootView = { rootView = it },
            ) {
                TranslationTargetLanguageSheet(
                    selectedCode = "en",
                    onSelect = {},
                    onDismiss = {},
                    followsAppLanguage = true,
                    onSelectFollowAppLanguage = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            rootView?.let { dispatchImeInsets(it, foldable673x841.imeHeightDp) }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("translation_language_picker_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("translation_language_search_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("translation_language_picker_list").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("translation_lang_option_follow_app").assertIsDisplayed()
    }

    @Test
    fun conferenceRosterSheet_rendersAdaptiveListCleanlyUnderTabletopImeUnifiedScroll() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val confId = UUID.fromString("aaaaaaaa-2222-4000-8000-000000000001")
        val mayaId = UUID.fromString("bbbbbbbb-2222-4000-8000-000000000002")
        val devonId = UUID.fromString("cccccccc-2222-4000-8000-000000000003")
        val conference = ConferenceSession(
            sessionId = confId,
            title = "Conference: Maya Lin, Devon Brooks",
            participantIds = setOf(mayaId, devonId),
            participantNames = mapOf(mayaId to "Maya Lin", devonId to "Devon Brooks"),
            startedAtMs = 1_765_000_000_000L,
            hostInitiated = true,
        )
        var rootView: View? = null

        composeRule.setContent {
            TabletopHost(
                spec = foldable704x704,
                withImeUnifiedScroll = true,
                onRootView = { rootView = it },
            ) {
                ConferenceConversationView(
                    host = app.host,
                    conference = conference,
                    entries = emptyList(),
                    mutedIds = emptySet(),
                    knownNames = mapOf(mayaId to "Maya Lin", devonId to "Devon Brooks"),
                    onBack = {},
                    onLeave = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            rootView?.let { dispatchImeInsets(it, foldable704x704.imeHeightDp) }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("conference_header_more_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("conference_roster_button").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("conference_roster_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("conference_roster_list").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("conference_roster_member_$mayaId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("conference_roster_add_participant_button").assertIsDisplayed()
    }
}
