package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelObjectHighlightState
import app.linkpoint.core.model.ParcelObjectOwner
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Contract and Compose UI tests for the dedicated Parcel Objects tab, auto-return timer,
 * selective owner highlight/return, Landing Point & Teleport Routing card, and viewport
 * Clear Highlight chip.
 */
@RunWith(RobolectricTestRunner::class)
class ParcelObjectsAndLandingUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun parcelAdminScreenWiresObjectsTabAutoReturnAndSelectiveOwnerReturn() {
        val src = loadPackage("app", "app.linkpoint.viewer.ui") + "\n" +
            loadPackage("app", "app.linkpoint.viewer.ui")
        val rootSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("Must define ParcelAdminTab.OBJECTS", src.contains("OBJECTS(\"Objects\", labelRes = R.string.enum_parcel_admin_tab_objects)"))
        assertTrue("Must wire objects sub-view to ParcelAdminTab.OBJECTS", src.contains("\"objects\" -> ParcelAdminTab.OBJECTS"))
        assertTrue(
            "Must expose objects entry in CSUB[SCREEN_PARCEL] with parcel_tab_ test tag",
            app.linkpoint.viewer.ScreenSubViewRegistry.CSUB[app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_PARCEL]
                ?.any { it.id == "objects" } == true &&
                rootSrc.contains("ScreenSubViewRegistry.SCREEN_PARCEL -> \"parcel_tab_\${entry.id}\""),
        )
        assertTrue("Must request parcel object owners on Objects tab", src.contains("requestParcelObjectOwners()"))
        assertTrue("Must collect parcelObjectOwners", src.contains("parcelObjectOwners.collectAsStateWithLifecycle()"))
        assertTrue("Must define modular ParcelObjectsSection", src.contains("internal fun ParcelObjectsSection("))
        assertTrue("Must provide auto-return input and apply button", src.contains("parcel_auto_return_input") && src.contains("parcel_auto_return_apply"))
        assertTrue("Must call setParcelAutoReturn", src.contains("host.session.setParcelAutoReturn("))
        assertTrue("Must use ThemedCheckboxRow for per-owner selection", src.contains("ThemedCheckboxRow("))
        assertTrue("Must gate Return Selected behind ConfirmDestructiveDialog", src.contains("parcel_return_selected") && src.contains("parcel_confirm_return_selected"))
        assertTrue("Must call returnParcelObjects with RT_LIST (16L)", src.contains("returnParcelObjects(16L, selectedIdsToReturn)"))
        assertFalse("Must not use raw Material Checkbox", Regex("""(?<![A-Za-z0-9_])Checkbox\s*\(""").containsMatchIn(src))
    }

    @Test
    fun parcelAdminScreenWiresLandingPointCardAndScopedParcelUpdateFlags() {
        val src = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue("Must render Landing Point card in Options tab", src.contains("parcel_landing_card"))
        assertTrue(
            "Must provide Blocked, Landing Point, and Anywhere routing chips",
            src.contains("parcel_landing_blocked") &&
                src.contains("parcel_landing_point") &&
                src.contains("parcel_landing_anywhere"),
        )
        assertTrue("Must provide Set to Here, Clear, and Apply Landing buttons", src.contains("parcel_landing_set_here") && src.contains("parcel_landing_clear") && src.contains("parcel_landing_apply"))
        assertTrue("General tab must save with ParcelUpdateFlags.GENERAL", src.contains("ParcelUpdateFlags.GENERAL"))
        assertTrue("Options flags must save with ParcelUpdateFlags.OPTIONS_FLAGS", src.contains("ParcelUpdateFlags.OPTIONS_FLAGS"))
        assertTrue("Landing card must save with ParcelUpdateFlags.LANDING", src.contains("ParcelUpdateFlags.LANDING"))
    }

    @Test
    fun validateParcelPassInputEnforcesPositivePriceAndHoursWhenEnabled() {
        val valid =
            validateParcelPassInput(
                sellPasses = true,
                priceText = " 50 ",
                hoursText = " 2.5 ",
            )
        assertTrue(valid.isValid)
        assertEquals(50, valid.passPrice)
        assertEquals(2.5f, valid.passHours, 0.0001f)
        assertNull(valid.priceErrorRes)
        assertNull(valid.hoursErrorRes)

        val zeroValues =
            validateParcelPassInput(
                sellPasses = true,
                priceText = "0",
                hoursText = "0",
            )
        assertFalse(zeroValues.isValid)
        assertEquals(R.string.settings_parcel_admin_pass_price_invalid, zeroValues.priceErrorRes)
        assertEquals(R.string.settings_parcel_admin_pass_hours_invalid, zeroValues.hoursErrorRes)

        val invalidText =
            validateParcelPassInput(
                sellPasses = true,
                priceText = "-10",
                hoursText = "NaN",
            )
        assertFalse(invalidText.isValid)
        assertEquals(R.string.settings_parcel_admin_pass_price_invalid, invalidText.priceErrorRes)
        assertEquals(R.string.settings_parcel_admin_pass_hours_invalid, invalidText.hoursErrorRes)

        val infiniteHours =
            validateParcelPassInput(
                sellPasses = true,
                priceText = "25",
                hoursText = "Infinity",
            )
        assertFalse(infiniteHours.isValid)
        assertNull(infiniteHours.priceErrorRes)
        assertEquals(R.string.settings_parcel_admin_pass_hours_invalid, infiniteHours.hoursErrorRes)

        val germanCommaHours =
            validateParcelPassInput(
                sellPasses = true,
                priceText = "25",
                hoursText = "1,5",
                locale = java.util.Locale.GERMANY,
            )
        assertTrue(germanCommaHours.isValid)
        assertEquals(25, germanCommaHours.passPrice)
        assertEquals(1.5f, germanCommaHours.passHours, 0.0001f)
        assertNull(germanCommaHours.hoursErrorRes)

        val usDotHours =
            validateParcelPassInput(
                sellPasses = true,
                priceText = "25",
                hoursText = "1.5",
                locale = java.util.Locale.US,
            )
        assertTrue(usDotHours.isValid)
        assertEquals(1.5f, usDotHours.passHours, 0.0001f)
        assertNull(usDotHours.hoursErrorRes)
    }

    @Test
    fun validateParcelPassInputAllowsSavingImmediatelyWhenDisabled() {
        val blankDisabled =
            validateParcelPassInput(
                sellPasses = false,
                priceText = "",
                hoursText = "",
                fallbackPrice = 40,
                fallbackHours = 3f,
            )
        assertTrue(blankDisabled.isValid)
        assertEquals(40, blankDisabled.passPrice)
        assertEquals(3f, blankDisabled.passHours, 0.0001f)
        assertNull(blankDisabled.priceErrorRes)
        assertNull(blankDisabled.hoursErrorRes)

        val zeroDisabled =
            validateParcelPassInput(
                sellPasses = false,
                priceText = "0",
                hoursText = "0",
                fallbackPrice = 40,
                fallbackHours = 3f,
            )
        assertTrue(zeroDisabled.isValid)
        assertEquals(0, zeroDisabled.passPrice)
        assertEquals(0f, zeroDisabled.passHours, 0.0001f)
    }

    @Test
    fun formatParcelPassHoursInputFormatsWholeDecimalAndNonPositiveValues() {
        assertEquals("0", formatParcelPassHoursInput(0f))
        assertEquals("0", formatParcelPassHoursInput(-1f))
        assertEquals("0", formatParcelPassHoursInput(Float.NaN))
        assertEquals("1", formatParcelPassHoursInput(1f))
        assertEquals("24", formatParcelPassHoursInput(24.0f))
        assertEquals("1.5", formatParcelPassHoursInput(1.5f))
    }

    @Test
    fun parcelObjectsSectionWiresShowTogglesHighlightSelectedShowOthersAndShowGroup() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val ownerA = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
        val ownerB = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")
        val owners = listOf(
            ParcelObjectOwner(ownerId = ownerA, isGroupOwned = false, count = 412, name = "Aria Vance"),
            ParcelObjectOwner(ownerId = ownerB, isGroupOwned = true, count = 190, name = "Haven Estates"),
        )
        var selectedOwners by mutableStateOf(emptySet<UUID>())
        var activeHighlight by mutableStateOf(ParcelObjectHighlightState())
        var highlightedOwner: UUID? = null
        var highlightSelectedCalls = 0
        var highlightOthersCalls = 0
        var highlightGroupCalls = 0
        var clearCalls = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    ParcelObjectsSection(
                        parcel = ParcelInfo(
                            localId = 7,
                            name = "Lakeside Parcel",
                            description = "",
                            areaSqm = 4096,
                            ownerId = ownerA,
                            maxPrims = 2048,
                            totalPrims = 1420,
                            musicUrl = "",
                            mediaUrl = "",
                        ),
                        host = app.host,
                        canManage = true,
                        saving = false,
                        savingAutoReturn = false,
                        autoReturnText = "0",
                        autoReturnError = null,
                        onAutoReturnTextChange = {},
                        onApplyAutoReturn = {},
                        objectOwners = owners,
                        knownNames = mapOf(ownerA to "Aria Vance"),
                        selectedOwnerIds = selectedOwners,
                        onToggleOwner = { id, checked ->
                            selectedOwners = if (checked) selectedOwners + id else selectedOwners - id
                        },
                        onRefreshOwners = {},
                        onRequestReturnSelected = {},
                        onRequestReturnOthers = {},
                        onRequestReturnGroup = {},
                        showScriptInfo = false,
                        onToggleScriptInfo = {},
                        landResourcesState = ResourceLoadState.Idle,
                        onRefreshScriptInfo = {},
                        activeHighlight = activeHighlight,
                        onHighlightOwner = { id ->
                            highlightedOwner = id
                            activeHighlight = ParcelObjectHighlightState(
                                active = true,
                                parcelLocalId = 7,
                                returnType = ParcelObjectHighlightState.RETURN_TYPE_LIST,
                                ownerIds = setOf(id),
                                localIds = setOf(101L),
                            )
                        },
                        onHighlightSelected = {
                            highlightSelectedCalls += 1
                            activeHighlight = ParcelObjectHighlightState(
                                active = true,
                                parcelLocalId = 7,
                                returnType = ParcelObjectHighlightState.RETURN_TYPE_LIST,
                                ownerIds = selectedOwners,
                                localIds = setOf(101L, 102L),
                            )
                        },
                        onHighlightOthers = {
                            highlightOthersCalls += 1
                            activeHighlight = ParcelObjectHighlightState(
                                active = true,
                                parcelLocalId = 7,
                                returnType = ParcelObjectHighlightState.RETURN_TYPE_OTHER,
                                localIds = setOf(201L),
                            )
                        },
                        onHighlightGroup = {
                            highlightGroupCalls += 1
                            activeHighlight = ParcelObjectHighlightState(
                                active = true,
                                parcelLocalId = 7,
                                returnType = ParcelObjectHighlightState.RETURN_TYPE_GROUP,
                                localIds = setOf(301L),
                            )
                        },
                        onClearHighlight = {
                            clearCalls += 1
                            activeHighlight = ParcelObjectHighlightState()
                        },
                    )
                }
            }
        }

        // Highlight Selected is disabled until at least one owner is checked
        val _ = composeRule.onNodeWithTag("parcel_highlight_selected").performScrollTo().assertIsNotEnabled()

        // Per-owner Show toggle activates highlight and second tap clears it
        val showOwnerNode = composeRule.onNodeWithTag("parcel_owner_show_$ownerA").performScrollTo()
        val _ = showOwnerNode.assertHeightIsAtLeast(48.dp)
        val _ = showOwnerNode.performClick()
        assertEquals(ownerA, highlightedOwner)
        assertTrue(activeHighlight.active)

        val _ = showOwnerNode.performClick()
        assertEquals(1, clearCalls)
        assertFalse(activeHighlight.active)

        // Selecting an owner enables Highlight Selected
        composeRule.runOnIdle { selectedOwners = setOf(ownerA) }
        val highlightSelectedNode = composeRule.onNodeWithTag("parcel_highlight_selected").performScrollTo()
        val _ = highlightSelectedNode.assertIsEnabled().assertHeightIsAtLeast(48.dp)
        val _ = highlightSelectedNode.performClick()
        assertEquals(1, highlightSelectedCalls)

        // Show Others toggles on and off
        val showOthersNode = composeRule.onNodeWithTag("parcel_highlight_others").performScrollTo()
        val _ = showOthersNode.assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, highlightOthersCalls)
        assertEquals(ParcelObjectHighlightState.RETURN_TYPE_OTHER, activeHighlight.returnType)
        val _ = showOthersNode.performClick()
        assertEquals(2, clearCalls)

        // Show Group toggles on and off
        val showGroupNode = composeRule.onNodeWithTag("parcel_highlight_group").performScrollTo()
        val _ = showGroupNode.assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, highlightGroupCalls)
        assertEquals(ParcelObjectHighlightState.RETURN_TYPE_GROUP, activeHighlight.returnType)
        val _ = showGroupNode.performClick()
        assertEquals(3, clearCalls)
    }

    @Test
    fun viewportClearHighlightChipDisplaysSummaryAndClearsHighlight() {
        var cleared = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelObjectHighlightHudChip(
                    summaryText = "Highlighting Aria Vance · 412 prims",
                    onClear = { cleared = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_parcel_highlight_chip").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Highlighting Aria Vance · 412 prims").assertIsDisplayed()
        val clearBtn = composeRule.onNodeWithTag("world_parcel_highlight_clear")
        val _ = clearBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        assertTrue(cleared)

        assertEquals(
            TopCenterBannerKind.PARCEL_OBJECT_HIGHLIGHT,
            WorldHudBannerQueue.selectHighestPriority(parcelObjectHighlightActive = true),
        )
        assertEquals(
            TopCenterBannerKind.PARCEL_OBJECT_HIGHLIGHT,
            WorldHudBannerQueue.selectHighestPriority(
                parcelObjectHighlightActive = true,
                cameraDecoupled = true,
            ),
        )
        assertNull(WorldHudBannerQueue.selectHighestPriority(parcelObjectHighlightActive = false))
    }
}
