package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import app.linkpoint.viewer.ui.components.AdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Verifies floating-keyboard (`WindowInsets.isImeVisible` with zero bottom inset) and
 * `LocalHostImeVisible` propagation across all migrated screens and modal editors.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EffectiveImeVisibilityMigrationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun dispatchImeInsets(
        view: View,
        visible: Boolean,
        bottomPx: Int,
    ) {
        composeRule.runOnUiThread {
            val imeInsets = if (bottomPx > 0) Insets.of(0, 0, 0, bottomPx) else Insets.NONE
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), imeInsets)
                .setVisible(WindowInsetsCompat.Type.ime(), visible)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        composeRule.waitForIdle()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: Any, fieldName: String, value: T) {
        val owner: Any = runCatching {
            session.javaClass.getDeclaredField(fieldName)
            session
        }.getOrElse {
            session.javaClass.declaredFields
                .filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session)
                    runCatching { delegate.javaClass.getDeclaredField(fieldName) }
                        .map { delegate }
                        .getOrNull()
                }
        }
        val field = owner.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun pipBoyInventoryTerminalFoldsSearchHeaderIntoListUnderFloatingKeyboard() {
        RuntimeEnvironment.setQualifiers("w412dp-h891dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val rootFolder = InventoryFolder(
            id = rootId,
            parentId = UUID(0L, 0L),
            name = "My Inventory",
            typeDefault = 8,
            version = 1,
        )
        val items = (1..6).map { idx ->
            InventoryItem(
                id = UUID(0L, idx.toLong()),
                parentId = rootId,
                name = "Floating Item $idx",
                description = "",
                assetType = 6,
                invType = 6,
                assetId = UUID(1L, idx.toLong()),
            )
        }
        setSessionFlow(
            host.session,
            "_inventory",
            InventoryState(
                rootId = rootId,
                folders = mapOf(rootId to rootFolder),
                items = mapOf(rootId to items),
                loaded = setOf(rootId),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(412f, 891f, WindowPostureState.FLAT),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(412.dp, 891.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
        composeRule.waitForIdle()

        // Tall viewport with IME closed: search input is pinned outside inventory_content_list.
        composeRule
            .onNode(
                hasTestTag("inventory_search_input") and
                    hasAnyAncestor(hasTestTag("inventory_content_list")),
                useUnmergedTree = true,
            )
            .assertDoesNotExist()

        // Floating keyboard (visible = true, bottomPx = 0) must fold chrome into inventory_content_list.
        dispatchImeInsets(view = checkNotNull(hostView), visible = true, bottomPx = 0)
        val _ = composeRule
            .onNode(
                hasTestTag("inventory_search_input") and
                    hasAnyAncestor(hasTestTag("inventory_content_list")),
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
    }

    @Test
    fun chatTranscriptListAutoScrollsToNewestMessageWhenFloatingKeyboardOpens() {
        RuntimeEnvironment.setQualifiers("w412dp-h891dp")
        var hostView: View? = null
        var viewportHeight by mutableStateOf(640.dp)
        val messages = (1..30).map { idx ->
            TranscriptMessage(
                id = idx.toLong(),
                timestampMs = 1_700_000_000_000L + idx * 1_000L,
                outgoing = idx % 2 == 0,
                senderHeader = "Resident $idx",
                bodyText = "Floating keyboard transcript message #$idx with enough text to occupy vertical space.",
                senderId = UUID(0L, idx.toLong()),
                actionSenderName = "Resident $idx",
                isObject = false,
                isHistorical = false,
            )
        }
        var lastVisibleIndex = -1

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val listState = rememberLazyListState()
                lastVisibleIndex = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                Box(Modifier.requiredSize(412.dp, viewportHeight)) {
                    TranscriptList(
                        messages = messages,
                        emptyMessage = "Empty",
                        clipboardLabel = "Chat",
                        rowTestTagPrefix = "floating_chat",
                        listState = listState,
                        initialAtBottom = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertEquals(messages.lastIndex, lastVisibleIndex)

        // Shrink viewport while opening a floating keyboard (0 px bottom inset): TranscriptList
        // must detect imeOpen = true via rememberEffectiveImeVisible() and re-pin to the newest message.
        viewportHeight = 260.dp
        dispatchImeInsets(view = checkNotNull(hostView), visible = true, bottomPx = 0)
        composeRule.mainClock.advanceTimeBy(600L)
        composeRule.waitForIdle()
        assertEquals(
            "Expected TranscriptList to stay auto-scrolled to newest message under floating IME",
            messages.lastIndex,
            lastVisibleIndex,
        )
    }

    @Test
    fun contactsScreenFoldsSearchHeaderIntoListUnderFloatingKeyboard() {
        RuntimeEnvironment.setQualifiers("w412dp-h891dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(412f, 891f, WindowPostureState.FLAT),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.requiredSize(412.dp, 891.dp)) {
                        ContactsScreen(host = app.host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule
            .onNode(
                hasTestTag("contacts_search_input") and
                    hasAnyAncestor(hasTestTag("contacts_friends_list")),
                useUnmergedTree = true,
            )
            .assertDoesNotExist()

        dispatchImeInsets(view = checkNotNull(hostView), visible = true, bottomPx = 0)
        val _ = composeRule
            .onNode(
                hasTestTag("contacts_search_input") and
                    hasAnyAncestor(hasTestTag("contacts_friends_list")),
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
    }

    @Test
    fun recentPeopleScreenFoldsSearchHeaderIntoListUnderFloatingKeyboard() {
        RuntimeEnvironment.setQualifiers("w412dp-h891dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(412f, 891f, WindowPostureState.FLAT),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.requiredSize(412.dp, 891.dp)) {
                        RecentPeopleScreen(host = app.host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule
            .onNode(
                hasTestTag("recent_people_search_input") and
                    hasAnyAncestor(hasTestTag("recent_people_list")),
                useUnmergedTree = true,
            )
            .assertDoesNotExist()

        dispatchImeInsets(view = checkNotNull(hostView), visible = true, bottomPx = 0)
        val _ = composeRule
            .onNode(
                hasTestTag("recent_people_search_input") and
                    hasAnyAncestor(hasTestTag("recent_people_list")),
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
    }

    @Test
    fun softKeyBarDimsNonOptInKeysWhenLocalHostImeVisibleIsTrue() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val softKeyHost = SoftKeyHost()
        var hostImeVisible by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(
                    hasNoTouchscreen = true,
                    hasDpadNavigation = true,
                    has12KeyKeyboard = true,
                ),
                LocalSoftKeyRegistry provides softKeyHost,
                LocalHostImeVisible provides hostImeVisible,
            ) {
                LinkpointTheme(palette = Palettes.byKey("obsidian"), layout = LayoutPacks.DEFAULT) {
                    RegisterSoftKeys(
                        left = SoftKeyAction("Options", allowDuringTextInput = false) {},
                        right = SoftKeyAction("Close", allowDuringTextInput = true) {},
                    )
                    SoftKeyBar()
                }
            }
        }
        composeRule.waitForIdle()

        fun textColorOf(tag: String): Color {
            val results = mutableListOf<TextLayoutResult>()
            val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
            val getLayout = node.config[SemanticsActions.GetTextLayoutResult]
            assertTrue("Expected GetTextLayoutResult action on $tag", getLayout.action?.invoke(results) == true)
            return results.first().layoutInput.style.color
        }

        val activeLeftColor = textColorOf("soft_key_left")
        val activeRightColor = textColorOf("soft_key_right")
        assertEquals(activeLeftColor, activeRightColor)

        hostImeVisible = true
        composeRule.waitForIdle()
        assertTrue(
            "Non-opt-in soft key must dim when LocalHostImeVisible is true",
            textColorOf("soft_key_left") != activeLeftColor,
        )
        assertEquals(
            "Opt-in soft key must remain active when LocalHostImeVisible is true",
            activeRightColor,
            textColorOf("soft_key_right"),
        )
    }

    @Test
    fun profileExtrasDialogFoldsQuickActionsIntoScrollableBodyWhenLocalHostImeVisibleIsTrue() {
        RuntimeEnvironment.setQualifiers("w840dp-h1000dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        val targetId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        var hostImeVisible by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(840f, 1000f, WindowPostureState.FLAT),
                LocalHostImeVisible provides hostImeVisible,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ProfileExtrasDialog(
                        host = app.host,
                        id = targetId,
                        name = "Aria Vance",
                        onSendIm = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("profile_im_btn").assertIsDisplayed()
        composeRule
            .onNode(
                hasTestTag("profile_im_btn") and hasAnyAncestor(hasScrollAction()),
                useUnmergedTree = true,
            )
            .assertDoesNotExist()

        hostImeVisible = true
        composeRule.waitForIdle()
        val _ = composeRule
            .onNode(
                hasTestTag("profile_im_btn") and hasAnyAncestor(hasScrollAction()),
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
    }

    @Test
    fun notecardEditorDialogUsesCompactLineBoundsWhenLocalHostImeVisibleIsTrue() {
        RuntimeEnvironment.setQualifiers("w412dp-h891dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var hostImeVisible by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(412f, 891f, WindowPostureState.FLAT),
                LocalHostImeVisible provides hostImeVisible,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NotecardEditorDialog(
                        host = app.host,
                        mode = NotecardEditMode.Create(folderId = UUID.randomUUID()),
                        onSaved = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val closedHeight = composeRule.onNodeWithTag("notecard_editor_body_input")
            .getUnclippedBoundsInRoot().height

        hostImeVisible = true
        composeRule.waitForIdle()
        val imeHeight = composeRule.onNodeWithTag("notecard_editor_body_input")
            .getUnclippedBoundsInRoot().height

        assertTrue(
            "Expected NotecardEditorDialog body field to shrink under LocalHostImeVisible " +
                "(closed=$closedHeight, ime=$imeHeight)",
            imeHeight < closedHeight,
        )
    }

    @Test
    fun offlineLslScriptEditorModalUsesCompactLineBoundsWhenLocalHostImeVisibleIsTrue() {
        RuntimeEnvironment.setQualifiers("w412dp-h891dp")
        var hostImeVisible by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(412f, 891f, WindowPostureState.FLAT),
                LocalHostImeVisible provides hostImeVisible,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineLslScriptEditorModal(
                        scriptName = "New Script",
                        initialSource = "default {}",
                        readOnly = false,
                        onDismiss = {},
                        onSave = { _, _ -> true },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val closedHeight = composeRule.onNodeWithTag("offline_script_editor_input")
            .getUnclippedBoundsInRoot().height

        hostImeVisible = true
        composeRule.waitForIdle()
        val imeHeight = composeRule.onNodeWithTag("offline_script_editor_input")
            .getUnclippedBoundsInRoot().height

        assertTrue(
            "Expected OfflineLslScriptEditorModal input to shrink under LocalHostImeVisible " +
                "(closed=$closedHeight, ime=$imeHeight)",
            imeHeight < closedHeight,
        )
    }

    @Test
    fun offlineNotecardEditorModalUsesCompactLineBoundsWhenLocalHostImeVisibleIsTrue() {
        RuntimeEnvironment.setQualifiers("w412dp-h891dp")
        var hostImeVisible by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(412f, 891f, WindowPostureState.FLAT),
                LocalHostImeVisible provides hostImeVisible,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineNotecardEditorModal(
                        notecardName = "Build Plan",
                        initialBody = "Line 1",
                        readOnly = false,
                        onDismiss = {},
                        onSave = { _, _ -> true },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val closedHeight = composeRule.onNodeWithTag("offline_notecard_editor_input")
            .getUnclippedBoundsInRoot().height

        hostImeVisible = true
        composeRule.waitForIdle()
        val imeHeight = composeRule.onNodeWithTag("offline_notecard_editor_input")
            .getUnclippedBoundsInRoot().height

        assertTrue(
            "Expected OfflineNotecardEditorModal input to shrink under LocalHostImeVisible " +
                "(closed=$closedHeight, ime=$imeHeight)",
            imeHeight < closedHeight,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun offlineOutboxNotecardDialogInsideBottomSheetHonorsHostFloatingIme() {
        RuntimeEnvironment.setQualifiers("w412dp-h891dp")
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(412f, 891f, WindowPostureState.FLAT),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedBottomSheet(
                        title = "Offline Outbox",
                        archetype = AdaptiveSheetArchetype.DEFAULT,
                        onDismissRequest = {},
                    ) {
                        Column(Modifier.height(120.dp)) {
                            OfflineOutboxNotecardDialog(
                                initialTitle = "Queued Note",
                                initialDescription = "Draft",
                                initialBody = "Body",
                                isEditing = false,
                                onDismiss = {},
                                onSave = { _, _, _, _ -> },
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val closedHeight = composeRule.onNodeWithTag("offline_outbox_notecard_body_input")
            .getUnclippedBoundsInRoot().height

        // Host window opens a floating keyboard (0 px bottom inset); ThemedBottomSheet ->
        // ThemedDialog propagates LocalHostImeVisible into OfflineOutboxNotecardDialog.
        dispatchImeInsets(view = checkNotNull(hostView), visible = true, bottomPx = 0)
        val imeHeight = composeRule.onNodeWithTag("offline_outbox_notecard_body_input")
            .getUnclippedBoundsInRoot().height

        assertTrue(
            "Expected nested OfflineOutboxNotecardDialog body input to shrink under host floating IME " +
                "(closed=$closedHeight, ime=$imeHeight)",
            imeHeight < closedHeight,
        )
    }

    @Test
    fun adaptiveSheetFillHeightExpandsWhenLocalHostImeVisibleOrFloatingImeIsActive() {
        RuntimeEnvironment.setQualifiers("w411dp-h891dp")
        var hostView: View? = null
        var hostImeVisible by mutableStateOf(false)
        var measuredSheetHeightPx = 0

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                CompositionLocalProvider(
                    LocalAdaptiveSheetSpec provides AdaptiveSheetSpec(
                        presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                        maxWidth = 411.dp,
                    ),
                    LocalHostImeVisible provides hostImeVisible,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(600.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .adaptiveSheetFillHeight(bottomSheetFraction = 0.6f)
                                .onSizeChanged { measuredSheetHeightPx = it.height }
                                .testTag("adaptive_sheet_host_ime_box"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val closedHeightPx = measuredSheetHeightPx
        assertTrue("Expected positive baseline sheet height, got $closedHeightPx", closedHeightPx > 0)

        hostImeVisible = true
        composeRule.waitForIdle()
        val hostImeHeightPx = measuredSheetHeightPx
        assertTrue(
            "Expected adaptiveSheetFillHeight to expand under LocalHostImeVisible " +
                "(closed=$closedHeightPx, hostIme=$hostImeHeightPx)",
            hostImeHeightPx > closedHeightPx,
        )

        hostImeVisible = false
        composeRule.waitForIdle()
        assertEquals(closedHeightPx, measuredSheetHeightPx)

        dispatchImeInsets(view = checkNotNull(hostView), visible = true, bottomPx = 0)
        assertTrue(
            "Expected adaptiveSheetFillHeight to expand under floating IME " +
                "(closed=$closedHeightPx, floatingIme=$measuredSheetHeightPx)",
            measuredSheetHeightPx > closedHeightPx,
        )
    }
}
