package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelObjectHighlightState
import app.linkpoint.core.model.ParcelObjectOwner
import app.linkpoint.core.model.ParcelReturnType
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ParcelObjectHighlightComposeRobolectricTest {

    @get:Rule(order = 0)
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule(order = 1)
    val composeRule = createComposeRule()

    private lateinit var host: ViewerHost

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<LinkpointApp>()
        host = ViewerHost(app)
    }

    @After
    fun tearDown() {
        host.close()
    }

    @Test
    fun perOwnerShowButtonTogglesHighlightOnAndOff() {
        val ownerA = ParcelObjectOwner(
            ownerId = UUID.fromString("11111111-1111-1111-1111-111111111111"),
            name = "Aria Resident",
            count = 14,
            isGroupOwned = false,
            onlineStatus = true,
        )
        var activeHighlight by mutableStateOf<ParcelObjectHighlightState?>(null)
        val toggledOwners = mutableListOf<UUID>()
        var clearCalls = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    ParcelObjectsSection(
                        parcel = testParcel(),
                        host = host,
                        canManage = true,
                        saving = false,
                        savingAutoReturn = false,
                        autoReturnText = "0",
                        autoReturnError = null,
                        onAutoReturnTextChange = {},
                        onApplyAutoReturn = {},
                        objectOwners = listOf(ownerA),
                        knownNames = emptyMap(),
                        selectedOwnerIds = emptySet(),
                        onToggleOwner = { _, _ -> },
                        onRefreshOwners = {},
                        onRequestReturnSelected = {},
                        onRequestReturnOthers = {},
                        onRequestReturnGroup = {},
                        showScriptInfo = false,
                        onToggleScriptInfo = {},
                        landResourcesState = ResourceLoadState.Idle,
                        onRefreshScriptInfo = {},
                        activeHighlight = activeHighlight,
                        onToggleHighlightOwner = { owner ->
                            toggledOwners += owner.ownerId
                            activeHighlight = ParcelObjectHighlightState(
                                parcelLocalId = 1,
                                returnType = ParcelReturnType.LIST,
                                ownerIds = setOf(owner.ownerId),
                                label = owner.name,
                                primCount = owner.count,
                            )
                        },
                        onClearHighlight = {
                            clearCalls += 1
                            activeHighlight = null
                        },
                    )
                }
            }
        }

        composeRule
            .onNodeWithTag("parcel_owner_show_${ownerA.ownerId}")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeRule.waitForIdle()
        assertEquals(listOf(ownerA.ownerId), toggledOwners)
        assertEquals(0, clearCalls)

        composeRule
            .onNodeWithTag("parcel_owner_show_${ownerA.ownerId}")
            .performScrollTo()
            .performClick()

        composeRule.waitForIdle()
        assertEquals(1, clearCalls)
    }

    @Test
    fun highlightSelectedShowOthersAndShowGroupInvokeExpectedCallbacks() {
        val ownerA = ParcelObjectOwner(
            ownerId = UUID.fromString("22222222-2222-2222-2222-222222222222"),
            name = "Builder One",
            count = 8,
            isGroupOwned = false,
            onlineStatus = true,
        )
        var selectedIds by mutableStateOf<Set<UUID>>(emptySet())
        var activeHighlight by mutableStateOf<ParcelObjectHighlightState?>(null)
        var highlightSelectedCalls = 0
        var showOthersCalls = 0
        var showGroupCalls = 0
        var clearCalls = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    ParcelObjectsSection(
                        parcel = testParcel(),
                        host = host,
                        canManage = true,
                        saving = false,
                        savingAutoReturn = false,
                        autoReturnText = "0",
                        autoReturnError = null,
                        onAutoReturnTextChange = {},
                        onApplyAutoReturn = {},
                        objectOwners = listOf(ownerA),
                        knownNames = emptyMap(),
                        selectedOwnerIds = selectedIds,
                        onToggleOwner = { id, checked ->
                            selectedIds = if (checked) selectedIds + id else selectedIds - id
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
                        onHighlightSelected = { highlightSelectedCalls += 1 },
                        onShowOthers = {
                            showOthersCalls += 1
                            activeHighlight = ParcelObjectHighlightState(
                                parcelLocalId = 1,
                                returnType = ParcelReturnType.OTHER,
                                label = "Others",
                            )
                        },
                        onShowGroup = {
                            showGroupCalls += 1
                            activeHighlight = ParcelObjectHighlightState(
                                parcelLocalId = 1,
                                returnType = ParcelReturnType.GROUP,
                                label = "Group",
                            )
                        },
                        onClearHighlight = {
                            clearCalls += 1
                            activeHighlight = null
                        },
                    )
                }
            }
        }

        composeRule
            .onNodeWithTag("parcel_highlight_selected")
            .performScrollTo()
            .assertIsNotEnabled()

        composeRule.runOnUiThread {
            selectedIds = setOf(ownerA.ownerId)
        }
        composeRule.waitForIdle()

        composeRule
            .onNodeWithTag("parcel_highlight_selected")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        assertEquals(1, highlightSelectedCalls)

        composeRule
            .onNodeWithTag("parcel_show_others")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, showOthersCalls)

        composeRule
            .onNodeWithTag("parcel_show_others")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, clearCalls)

        composeRule
            .onNodeWithTag("parcel_show_group")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, showGroupCalls)

        composeRule
            .onNodeWithTag("parcel_show_group")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(2, clearCalls)
    }

    @Test
    fun showOwnerCategoryAndInlineHighlightBannerClearInvokeExpectedCallbacks() {
        var activeHighlight by mutableStateOf<ParcelObjectHighlightState?>(null)
        var showOwnerCalls = 0
        var clearCalls = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    ParcelObjectsSection(
                        parcel = testParcel(),
                        host = host,
                        canManage = true,
                        saving = false,
                        savingAutoReturn = false,
                        autoReturnText = "0",
                        autoReturnError = null,
                        onAutoReturnTextChange = {},
                        onApplyAutoReturn = {},
                        objectOwners = emptyList(),
                        knownNames = emptyMap(),
                        selectedOwnerIds = emptySet(),
                        onToggleOwner = { _, _ -> },
                        onRefreshOwners = {},
                        onRequestReturnSelected = {},
                        onRequestReturnOthers = {},
                        onRequestReturnGroup = {},
                        showScriptInfo = false,
                        onToggleScriptInfo = {},
                        landResourcesState = ResourceLoadState.Idle,
                        onRefreshScriptInfo = {},
                        activeHighlight = activeHighlight,
                        onShowOwner = {
                            showOwnerCalls += 1
                            activeHighlight = ParcelObjectHighlightState(
                                parcelLocalId = 1,
                                returnType = ParcelReturnType.OWNER,
                                label = "Owner",
                                primCount = 24,
                                objectCount = 6,
                            )
                        },
                        onClearHighlight = {
                            clearCalls += 1
                            activeHighlight = null
                        },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("parcel_objects_highlight_banner").assertDoesNotExist()

        composeRule
            .onNodeWithTag("parcel_show_owner")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, showOwnerCalls)

        composeRule
            .onNodeWithTag("parcel_objects_highlight_banner")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule
            .onNodeWithText("Highlighting Owner", substring = true)
            .assertIsDisplayed()

        composeRule
            .onNodeWithTag("parcel_objects_highlight_clear")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, clearCalls)
        composeRule.onNodeWithTag("parcel_objects_highlight_banner").assertDoesNotExist()
    }

    @Test
    fun parcelObjectHighlightHudBannerDisplaysSummaryAndClearsOnClick() {
        var cleared = false
        val highlight = ParcelObjectHighlightState(
            parcelLocalId = 1,
            returnType = ParcelReturnType.LIST,
            ownerIds = setOf(UUID.fromString("33333333-3333-3333-3333-333333333333")),
            label = "Aria Resident",
            primCount = 14,
            objectCount = 4,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelObjectHighlightHudBanner(
                    highlight = highlight,
                    highlightedCount = 4,
                    onClear = { cleared = true },
                )
            }
        }

        composeRule.onNodeWithTag("world_parcel_highlight_banner").assertIsDisplayed()
        composeRule.onNodeWithText("Aria Resident", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("world_parcel_highlight_clear_button")
            .assertIsDisplayed()
            .performClick()

        assertTrue(cleared)
    }

    private fun testParcel(): ParcelInfo = ParcelInfo(
        localId = 1,
        name = "Test Parcel",
        description = "",
        ownerId = UUID.fromString("44444444-4444-4444-4444-444444444444"),
        areaSqm = 1024,
        totalPrims = 120,
        maxPrims = 400,
        musicUrl = "",
        mediaUrl = "",
    )
}
