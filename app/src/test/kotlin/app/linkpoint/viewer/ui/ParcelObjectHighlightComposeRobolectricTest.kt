package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
import org.junit.Assert.assertFalse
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

    @Test
    fun perOwnerShowButtonAccessibleNameMatchesVisibleLabelInBothStates() {
        val ownerA = ParcelObjectOwner(
            ownerId = UUID.fromString("55555555-5555-5555-5555-555555555555"),
            name = "Aria Resident",
            count = 14,
            isGroupOwned = false,
            onlineStatus = true,
        )
        var activeHighlight by mutableStateOf<ParcelObjectHighlightState?>(null)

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
                            activeHighlight = ParcelObjectHighlightState(
                                parcelLocalId = 1,
                                returnType = ParcelReturnType.LIST,
                                ownerIds = setOf(owner.ownerId),
                                label = owner.name,
                                primCount = owner.count,
                            )
                        },
                        onClearHighlight = { activeHighlight = null },
                    )
                }
            }
        }

        val tag = "parcel_owner_show_${ownerA.ownerId}"
        val buttonNode = composeRule.onNodeWithTag(tag)
        buttonNode.performScrollTo().assertIsDisplayed()

        // Inactive state: contentDescription starts with visible "Show" label.
        assertLabelInName(tag, buttonNode, expectedVisibleLabel = "Show", expectedOwnerName = "Aria Resident")

        // Activate highlight and verify contentDescription still starts with visible "Show" label.
        buttonNode.performClick()
        composeRule.waitForIdle()
        assertLabelInName(tag, buttonNode, expectedVisibleLabel = "Show", expectedOwnerName = "Aria Resident")
    }

    @Test
    fun highlightToggleButtonsExposeToggleableStateAndStateDescription() {
        val ownerA = ParcelObjectOwner(
            ownerId = UUID.fromString("66666666-6666-6666-6666-666666666666"),
            name = "Aria Resident",
            count = 14,
            isGroupOwned = false,
            onlineStatus = true,
        )
        var activeHighlight by mutableStateOf<ParcelObjectHighlightState?>(null)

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
                            activeHighlight = ParcelObjectHighlightState(
                                parcelLocalId = 1,
                                returnType = ParcelReturnType.LIST,
                                ownerIds = setOf(owner.ownerId),
                                label = owner.name,
                                primCount = owner.count,
                            )
                        },
                        onShowOwner = {
                            activeHighlight = ParcelObjectHighlightState(
                                parcelLocalId = 1,
                                returnType = ParcelReturnType.OWNER,
                                label = "Owner",
                            )
                        },
                        onShowGroup = {
                            activeHighlight = ParcelObjectHighlightState(
                                parcelLocalId = 1,
                                returnType = ParcelReturnType.GROUP,
                                label = "Group",
                            )
                        },
                        onShowOthers = {
                            activeHighlight = ParcelObjectHighlightState(
                                parcelLocalId = 1,
                                returnType = ParcelReturnType.OTHER,
                                label = "Others",
                            )
                        },
                        onClearHighlight = { activeHighlight = null },
                    )
                }
            }
        }

        val ownerShowTag = "parcel_owner_show_${ownerA.ownerId}"
        val toggleTags = listOf(
            ownerShowTag,
            "parcel_show_owner",
            "parcel_show_group",
            "parcel_show_others",
        )

        // Initially all 4 highlight toggles are Off / "Not highlighted".
        for (tag in toggleTags) {
            assertToggleHighlightSemantics(tag, expectedChecked = false)
        }

        // Toggle each of the 4 controls On -> verify active semantics on it and inactive on siblings -> toggle Off.
        for (activeTag in toggleTags) {
            composeRule.onNodeWithTag(activeTag).performScrollTo().performClick()
            composeRule.waitForIdle()
            for (tag in toggleTags) {
                assertToggleHighlightSemantics(tag, expectedChecked = tag == activeTag)
            }
            composeRule.onNodeWithTag(activeTag).performScrollTo().performClick()
            composeRule.waitForIdle()
            assertToggleHighlightSemantics(activeTag, expectedChecked = false)
        }
    }

    @Test
    fun allNineActionButtonsWrapWithoutTruncationAt320DpAnd200PercentFontScale() {
        val ownerA = ParcelObjectOwner(
            ownerId = UUID.fromString("77777777-7777-7777-7777-777777777777"),
            name = "Aria Resident",
            count = 14,
            isGroupOwned = false,
            onlineStatus = true,
        )
        val activeHighlight = ParcelObjectHighlightState(
            parcelLocalId = 1,
            returnType = ParcelReturnType.OWNER,
            label = "Owner",
            primCount = 24,
            objectCount = 6,
        )

        val selectedIds = (0 until 100).map { index ->
            if (index == 0) ownerA.ownerId else UUID.nameUUIDFromBytes("owner-$index".toByteArray())
        }.toSet()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    Box(modifier = Modifier.width(320.dp)) {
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
                            )
                        }
                    }
                }
            }
        }

        val allNineButtonTags = listOf(
            "parcel_objects_highlight_clear",
            "parcel_owner_show_${ownerA.ownerId}",
            "parcel_highlight_selected",
            "parcel_return_selected",
            "parcel_show_owner",
            "parcel_show_group",
            "parcel_show_others",
            "parcel_return_others",
            "parcel_return_group",
        )

        val failures = mutableListOf<String>()
        for (tag in allNineButtonTags) {
            val node = composeRule.onNodeWithTag(tag)
            node.performScrollTo().assertIsDisplayed()
            val error = checkButtonTextNotTruncated(tag, node)
            if (error != null) {
                failures += error
            }
        }
        assertTrue(
            "Truncated/overflowing button labels at 320dp / 2.0x fontScale:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    private fun assertLabelInName(
        tag: String,
        node: SemanticsNodeInteraction,
        expectedVisibleLabel: String,
        expectedOwnerName: String,
    ) {
        val config = node.fetchSemanticsNode().config
        val visibleText = config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
        val contentDescriptions = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        assertTrue(
            "Expected $tag visible text to contain '$expectedVisibleLabel', was '$visibleText'",
            visibleText.contains(expectedVisibleLabel),
        )
        assertTrue(
            "Expected $tag to expose a ContentDescription",
            contentDescriptions.isNotEmpty(),
        )
        val cd = contentDescriptions.first()
        assertTrue(
            "Expected $tag ContentDescription '$cd' to start with visible label '$expectedVisibleLabel' (WCAG 2.5.3)",
            cd.startsWith(expectedVisibleLabel, ignoreCase = true),
        )
        assertTrue(
            "Expected $tag ContentDescription '$cd' to identify owner '$expectedOwnerName'",
            cd.contains(expectedOwnerName),
        )
    }

    private fun assertToggleHighlightSemantics(
        tag: String,
        expectedChecked: Boolean,
    ) {
        val node = composeRule.onNodeWithTag(tag)
        node.performScrollTo().assertIsDisplayed()
        val config = node.fetchSemanticsNode().config
        assertEquals(
            "Unexpected ToggleableState on $tag",
            ToggleableState(expectedChecked),
            config.getOrNull(SemanticsProperties.ToggleableState),
        )
        assertEquals(
            "Unexpected stateDescription on $tag",
            if (expectedChecked) "Highlighted" else "Not highlighted",
            config.getOrNull(SemanticsProperties.StateDescription),
        )
    }

    private fun checkButtonTextNotTruncated(
        tag: String,
        node: SemanticsNodeInteraction,
    ): String? {
        val results = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        val invoked = action?.invoke(results) == true
        if (!invoked || results.isEmpty()) {
            return "$tag: missing GetTextLayoutResult"
        }
        val layout = results.first()
        val lastLine = layout.lineCount - 1
        val fullText = layout.layoutInput.text.text
        val visibleEnd = layout.getLineEnd(lastLine, visibleEnd = true)
        val maxLineRight = (0 until layout.lineCount).maxOf { layout.getLineRight(it) }
        val exceedsBoxWidth = maxLineRight > layout.size.width + 1f
        val singleLineCapped = layout.layoutInput.maxLines == 1
        if (
            singleLineCapped ||
            layout.didOverflowHeight ||
            layout.isLineEllipsized(lastLine) ||
            visibleEnd < fullText.length ||
            exceedsBoxWidth
        ) {
            return "$tag ('$fullText'): " +
                "maxLines=${layout.layoutInput.maxLines}, lines=${layout.lineCount}, " +
                "didOverflowHeight=${layout.didOverflowHeight}, " +
                "ellipsized=${layout.isLineEllipsized(lastLine)}, " +
                "visibleEnd=$visibleEnd/${fullText.length}, " +
                "maxLineRight=$maxLineRight, size=${layout.size}"
        }
        return null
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
