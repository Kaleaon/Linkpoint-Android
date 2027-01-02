package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AvatarClassifiedDetail
import app.linkpoint.core.model.EventDirectoryInfo
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.ParcelDirectoryInfo
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Behavioral Robolectric Compose layout regression tests at `w640dp-h360dp-land` and
 * `fontScale = 2.0f` verifying that the 4 Grid Search detail dialogs, the Area Search filter
 * sheet, and the AO import result dialog keep all trailing actions and hints visible,
 * clickable, non-zero in bounds, and meeting the 48.dp minimum touch-target contract when
 * body content overflows.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w640dp-h360dp-land")
class ModalPinnedFooterSlotsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    private fun longOverflowingDescription(topic: String): String = (1..24).joinToString("\n") { idx ->
        "$topic detailed description paragraph $idx explaining regional landmarks, parcel rules, and resident visitor guidance."
    }

    private fun assertActionVisibleWith48dpTarget(tag: String) {
        val node = composeRule.onNodeWithTag(tag)
        val _ = node.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val bounds = node.getBoundsInRoot()
        assertTrue(
            "Expected $tag to have positive width, got ${bounds.right - bounds.left}",
            (bounds.right - bounds.left) > 0.dp,
        )
        assertTrue(
            "Expected $tag to have >= 48.dp height, got ${bounds.bottom - bounds.top}",
            (bounds.bottom - bounds.top) >= 48.dp,
        )
        assertTrue(
            "Expected $tag bottom (${bounds.bottom}) to stay within 360.dp landscape viewport",
            bounds.bottom <= 361.dp,
        )
    }

    @Test
    fun gridSearchPlaceDialogPinsFooterActionsAt360dpAnd2xFontScale() {
        var ownerClicks = 0
        var mapClicks = 0
        var teleportClicks = 0
        val info = ParcelDirectoryInfo(
            parcelId = UUID.fromString("10000000-0000-4000-8000-000000000001"),
            ownerId = UUID.fromString("10000000-0000-4000-8000-000000000002"),
            name = "Caledon Oxbridge University",
            description = longOverflowingDescription("Place"),
            actualArea = 4096,
            billableArea = 4096,
            flags = 0,
            globalX = 256000f + 128f,
            globalY = 256000f + 128f,
            globalZ = 25f,
            simName = "Caledon Oxbridge",
            snapshotId = UUID(0L, 0L),
            dwell = 4820f,
            salePrice = 0,
            auctionId = 0,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    GridSearchPlaceDetailDialog(
                        info = info,
                        parcelFallbackLabel = "Parcel",
                        isConnected = true,
                        onOpenOwnerProfile = { ownerClicks++ },
                        onShowOnMap = { mapClicks++ },
                        onTeleport = { teleportClicks++ },
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertActionVisibleWith48dpTarget("grid_search_place_owner_profile")
        assertActionVisibleWith48dpTarget("grid_search_place_show_on_map")
        assertActionVisibleWith48dpTarget("grid_search_place_teleport")

        val _ = composeRule.onNodeWithTag("grid_search_place_owner_profile").performClick()
        val _ = composeRule.onNodeWithTag("grid_search_place_show_on_map").performClick()
        val _ = composeRule.onNodeWithTag("grid_search_place_teleport").performClick()
        composeRule.waitForIdle()

        assertEquals(1, ownerClicks)
        assertEquals(1, mapClicks)
        assertEquals(1, teleportClicks)
    }

    @Test
    fun gridSearchEventDialogPinsFooterActionsAt360dpAnd2xFontScale() {
        var saveCalendarClicks = 0
        var remindClicks = 0
        var hostProfileClicks = 0
        var mapClicks = 0
        var teleportClicks = 0
        val info = EventDirectoryInfo(
            eventId = 4242L,
            creator = "Resident Host",
            name = "Live Acoustic Evening at Oxbridge",
            category = "Live Music",
            description = longOverflowingDescription("Event"),
            date = "2026-12-26 19:00 SLT",
            dateUtc = 1798340400L,
            durationMinutes = 90L,
            cover = 0L,
            amount = 0L,
            simName = "Caledon Oxbridge",
            globalX = 256000.0 + 128.0,
            globalY = 256000.0 + 128.0,
            globalZ = 25.0,
            eventFlags = 0L,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    GridSearchEventDetailDialog(
                        info = info,
                        ownerId = UUID.fromString("20000000-0000-4000-8000-000000000002"),
                        hasEventDraft = true,
                        hasExistingReminder = false,
                        isConnected = true,
                        onSaveCalendar = { saveCalendarClicks++ },
                        onRemindMe = { remindClicks++ },
                        onOpenHostProfile = { hostProfileClicks++ },
                        onShowOnMap = { mapClicks++ },
                        onTeleport = { teleportClicks++ },
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertActionVisibleWith48dpTarget("grid_search_event_remind_me")
        assertActionVisibleWith48dpTarget("grid_search_event_teleport")
        assertActionVisibleWith48dpTarget("grid_search_event_more_actions")
        composeRule.onNodeWithTag("grid_search_event_save_calendar").assertDoesNotExist()
        composeRule.onNodeWithTag("grid_search_event_host_profile").assertDoesNotExist()
        composeRule.onNodeWithTag("grid_search_event_show_on_map").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("grid_search_event_more_actions").performClick()
        composeRule.waitForIdle()
        assertActionVisibleWith48dpTarget("grid_search_event_save_calendar")
        val _ = composeRule.onNodeWithTag("grid_search_event_save_calendar").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_search_event_more_actions").performClick()
        composeRule.waitForIdle()
        assertActionVisibleWith48dpTarget("grid_search_event_host_profile")
        val _ = composeRule.onNodeWithTag("grid_search_event_host_profile").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_search_event_more_actions").performClick()
        composeRule.waitForIdle()
        assertActionVisibleWith48dpTarget("grid_search_event_show_on_map")
        val _ = composeRule.onNodeWithTag("grid_search_event_show_on_map").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_search_event_remind_me").performClick()
        val _ = composeRule.onNodeWithTag("grid_search_event_teleport").performClick()
        composeRule.waitForIdle()

        assertEquals(1, saveCalendarClicks)
        assertEquals(1, remindClicks)
        assertEquals(1, hostProfileClicks)
        assertEquals(1, mapClicks)
        assertEquals(1, teleportClicks)
    }

    @Test
    fun gridSearchGroupDialogPinsFooterActionsAt360dpAnd2xFontScale() {
        var founderClicks = 0
        var joinClicks = 0
        val profile = GroupProfile(
            groupId = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            name = "Linkpoint Explorers Guild",
            charter = longOverflowingDescription("Group charter"),
            memberTitle = "Explorer",
            founderId = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            insigniaId = UUID(0L, 0L),
            membershipFee = 0,
            openEnrollment = true,
            memberCount = 512,
            roleCount = 5,
        )
        val controller = GroupJoinController()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    GridSearchGroupDetailDialog(
                        profile = profile,
                        isMember = false,
                        needsFeeConfirmation = false,
                        isConnected = true,
                        groupJoinController = controller,
                        onOpenFounderProfile = { founderClicks++ },
                        onActivateTag = {},
                        onStartGroupChat = {},
                        onDispatchJoin = { joinClicks++ },
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertActionVisibleWith48dpTarget("grid_search_group_founder_profile")
        assertActionVisibleWith48dpTarget("grid_search_group_join")

        val _ = composeRule.onNodeWithTag("grid_search_group_founder_profile").performClick()
        val _ = composeRule.onNodeWithTag("grid_search_group_join").performClick()
        composeRule.waitForIdle()

        assertEquals(1, founderClicks)
        assertEquals(1, joinClicks)
    }

    @Test
    fun gridSearchClassifiedDialogPinsFooterActionsAt360dpAnd2xFontScale() {
        var creatorClicks = 0
        var mapClicks = 0
        var teleportClicks = 0
        val detail = AvatarClassifiedDetail(
            classifiedId = UUID.fromString("40000000-0000-4000-8000-000000000001"),
            creatorId = UUID.fromString("40000000-0000-4000-8000-000000000002"),
            creationDate = 1798000000L,
            expirationDate = 1800000000L,
            category = 1,
            name = "Artisan Skybox Furnishings",
            description = longOverflowingDescription("Classified listing"),
            parcelId = UUID.fromString("40000000-0000-4000-8000-000000000003"),
            parentEstate = 1L,
            snapshotId = UUID(0L, 0L),
            simName = "Bay City",
            posGlobalX = 256000.0 + 96.0,
            posGlobalY = 256000.0 + 144.0,
            posGlobalZ = 32.0,
            parcelName = "Bay City Showroom",
            flags = 0,
            priceForListing = 500,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    GridSearchClassifiedDetailDialog(
                        detail = detail,
                        isConnected = true,
                        onOpenCreatorProfile = { creatorClicks++ },
                        onShowOnMap = { mapClicks++ },
                        onTeleport = { teleportClicks++ },
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertActionVisibleWith48dpTarget("grid_search_classified_creator_profile")
        assertActionVisibleWith48dpTarget("grid_search_classified_show_on_map")
        assertActionVisibleWith48dpTarget("grid_search_classified_teleport")

        val _ = composeRule.onNodeWithTag("grid_search_classified_creator_profile").performClick()
        val _ = composeRule.onNodeWithTag("grid_search_classified_show_on_map").performClick()
        val _ = composeRule.onNodeWithTag("grid_search_classified_teleport").performClick()
        composeRule.waitForIdle()

        assertEquals(1, creatorClicks)
        assertEquals(1, mapClicks)
        assertEquals(1, teleportClicks)
    }

    @Test
    fun areaSearchFilterSheetKeepsResetAndApplyReachableAnd48dpAt360dpAnd2xFontScale() {
        val host = createHost("modal_pinned_area_filter_prefs")
        var resetClicks = 0
        var applyClicks = 0

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AreaSearchFilterSheet(
                        host = host,
                        initialDraft = AreaSearchFilterDraft(),
                        includeObjects = true,
                        includeAvatars = true,
                        onlyHoverText = false,
                        onlyLights = false,
                        freezeOrder = false,
                        selectedRange = AreaSearchRange.REGION,
                        onToggleIncludeObjects = {},
                        onToggleIncludeAvatars = {},
                        onToggleOnlyHoverText = {},
                        onToggleOnlyLights = {},
                        onToggleFreezeOrder = {},
                        onSelectRange = {},
                        onApply = { applyClicks++ },
                        onReset = { resetClicks++ },
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // If compactHeightScrollAdaptive activates unified scroll at 360dp + 2.0x fontScale,
        // performScrollTo brings the footer buttons cleanly into the viewport; if pinned,
        // they are already visible without scrolling.
        val resetNode = composeRule.onNodeWithTag("area_filter_reset")
        val applyNode = composeRule.onNodeWithTag("area_filter_apply")
        val _ = runCatching { resetNode.performScrollTo() }
        val _ = resetNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = applyNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val resetBounds = resetNode.getBoundsInRoot()
        val applyBounds = applyNode.getBoundsInRoot()
        assertTrue(
            "Expected area_filter_reset positive width, got ${resetBounds.right - resetBounds.left}",
            (resetBounds.right - resetBounds.left) > 0.dp,
        )
        assertTrue(
            "Expected area_filter_apply positive width, got ${applyBounds.right - applyBounds.left}",
            (applyBounds.right - applyBounds.left) > 0.dp,
        )

        val _ = resetNode.performClick()
        val _ = applyNode.performClick()
        composeRule.waitForIdle()

        assertEquals(1, resetClicks)
        assertEquals(1, applyClicks)
    }

    @Test
    fun aoImportResultDialogShowsMissingHintAndDoneButtonWith25MissingEntriesAt360dpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val expectedHint = app.getString(R.string.world_world_ao_import_missing_hint)
        var dismissClicks = 0
        val missingAnimations = (1..25).map { idx -> "Missing_Animation_Asset_%02d".format(idx) }

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AoImportResultDialog(
                        setName = "Everyday AO",
                        importedCount = 12,
                        populatedSlotCount = 4,
                        missingAnimations = missingAnimations,
                        onDismiss = { dismissClicks++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val hintNode = composeRule.onNodeWithText(expectedHint)
        val _ = hintNode.assertIsDisplayed()
        val hintBounds = hintNode.getBoundsInRoot()
        assertTrue(
            "Expected trailing missing-animations hint to have positive height, got ${hintBounds.bottom - hintBounds.top}",
            (hintBounds.bottom - hintBounds.top) > 0.dp,
        )
        assertTrue(
            "Expected trailing missing-animations hint (${hintBounds.bottom}) to stay within 360.dp viewport",
            hintBounds.bottom <= 361.dp,
        )

        assertActionVisibleWith48dpTarget("ao_import_result_done")
        val _ = composeRule.onNodeWithTag("ao_import_result_done").performClick()
        composeRule.waitForIdle()

        assertEquals(1, dismissClicks)
    }
}
