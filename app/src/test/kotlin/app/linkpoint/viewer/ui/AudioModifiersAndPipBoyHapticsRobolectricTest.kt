package app.linkpoint.viewer.ui

import android.content.Context
import android.widget.FrameLayout
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.LocalHapticsEnabled
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.PipBoyTerminalLogRow
import app.linkpoint.viewer.ui.components.ThemedHairlineChipTab
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioCombinedClickable
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.resolveHairlineChipTabTokens
import app.linkpoint.viewer.world.ExternalPresentationDisplay
import app.linkpoint.viewer.world.ExternalPresentationState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class AudioModifiersAndPipBoyHapticsRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class RecordingHapticView(context: Context) : FrameLayout(context) {
        val performedConstants = mutableListOf<Int>()

        override fun performHapticFeedback(feedbackConstant: Int): Boolean {
            performedConstants += feedbackConstant
            return true
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionConnected(session: ViewerSession, connected: Boolean) {
        val field = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<ConnectionState>).value =
            if (connected) ConnectionState.CONNECTED else ConnectionState.DISCONNECTED
    }

    @Test
    fun audioClickable_defaultsSilentAndDispatchesOptInHapticHonoringEnabledAndLocalHapticsEnabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val recordingView = RecordingHapticView(app)
        val sounds = mutableListOf<UiInteractionSound>()
        var hapticsEnabled by mutableStateOf(true)
        var clicks = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalView provides recordingView,
                LocalHapticsEnabled provides hapticsEnabled,
                LocalUiAudioFeedback provides { sounds += it },
            ) {
                val interactionSource = remember { MutableInteractionSource() }
                Column {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .audioClickable(onClick = { clicks++ })
                            .testTag("default_clickable"),
                    )
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .audioClickable(
                                hapticEffect = HapticEffect.CHIP_TAP,
                                onClick = { clicks++ },
                            )
                            .testTag("optin_clickable"),
                    )
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .audioClickable(
                                interactionSource = interactionSource,
                                indication = null,
                                hapticEffect = HapticEffect.SELECTION_TICK,
                                onClick = { clicks++ },
                            )
                            .testTag("overload_clickable"),
                    )
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .audioClickable(
                                enabled = false,
                                hapticEffect = HapticEffect.CHIP_TAP,
                                onClick = { clicks++ },
                            )
                            .testTag("disabled_clickable"),
                    )
                }
            }
        }

        val chipTap = LinkpointHaptics.resolveConstant(HapticEffect.CHIP_TAP)
        val selectionTick = LinkpointHaptics.resolveConstant(HapticEffect.SELECTION_TICK)

        // Default audioClickable emits audio only, zero haptics.
        val _ = composeRule.onNodeWithTag("default_clickable").performClick()
        composeRule.waitForIdle()
        assertEquals(1, clicks)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), sounds)
        assertEquals(emptyList<Int>(), recordingView.performedConstants)

        // Opt-in hapticEffect dispatches CHIP_TAP.
        val _ = composeRule.onNodeWithTag("optin_clickable").performClick()
        composeRule.waitForIdle()
        assertEquals(2, clicks)
        assertEquals(listOf(chipTap), recordingView.performedConstants)

        // InteractionSource/indication overload dispatches SELECTION_TICK.
        val _ = composeRule.onNodeWithTag("overload_clickable").performClick()
        composeRule.waitForIdle()
        assertEquals(3, clicks)
        assertEquals(listOf(chipTap, selectionTick), recordingView.performedConstants)

        // Disabled audioClickable emits neither audio nor haptic.
        val soundsBeforeDisabled = sounds.size
        val _ = composeRule.onNodeWithTag("disabled_clickable").performClick()
        composeRule.waitForIdle()
        assertEquals(3, clicks)
        assertEquals(soundsBeforeDisabled, sounds.size)
        assertEquals(listOf(chipTap, selectionTick), recordingView.performedConstants)

        // Disabling LocalHapticsEnabled suppresses haptics while keeping audio and click handler.
        composeRule.runOnUiThread { hapticsEnabled = false }
        composeRule.waitForIdle()
        val soundsBeforeOff = sounds.size
        val _ = composeRule.onNodeWithTag("optin_clickable").performClick()
        composeRule.waitForIdle()
        assertEquals(4, clicks)
        assertEquals(soundsBeforeOff + 1, sounds.size)
        assertEquals(listOf(chipTap, selectionTick), recordingView.performedConstants)
    }

    @Test
    fun audioSelectable_honorsDefaultsSuppressWhenSelectedAndLocalHapticsEnabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val recordingView = RecordingHapticView(app)
        val sounds = mutableListOf<UiInteractionSound>()
        var hapticsEnabled by mutableStateOf(true)
        var selectedTab by mutableStateOf("a")

        composeRule.setContent {
            CompositionLocalProvider(
                LocalView provides recordingView,
                LocalHapticsEnabled provides hapticsEnabled,
                LocalUiAudioFeedback provides { sounds += it },
            ) {
                val interactionSource = remember { MutableInteractionSource() }
                Column {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .audioSelectable(
                                selected = selectedTab == "default",
                                role = Role.Tab,
                                onClick = { selectedTab = "default" },
                            )
                            .testTag("default_selectable"),
                    )
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .audioSelectable(
                                selected = selectedTab == "a",
                                role = Role.Tab,
                                sound = UiInteractionSound.TAB_SWITCH,
                                hapticEffect = HapticEffect.SELECTION_TICK,
                                onClick = { selectedTab = "a" },
                            )
                            .testTag("tab_a"),
                    )
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .audioSelectable(
                                selected = selectedTab == "b",
                                interactionSource = interactionSource,
                                indication = null,
                                role = Role.Tab,
                                sound = UiInteractionSound.TAB_SWITCH,
                                hapticEffect = HapticEffect.SELECTION_TICK,
                                onClick = { selectedTab = "b" },
                            )
                            .testTag("tab_b"),
                    )
                }
            }
        }

        val selectionTick = LinkpointHaptics.resolveConstant(HapticEffect.SELECTION_TICK)

        // Default audioSelectable emits audio with zero haptics.
        val _ = composeRule.onNodeWithTag("default_selectable").performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<Int>(), recordingView.performedConstants)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), sounds)

        // Selecting inactive tab_b emits both TAB_SWITCH and SELECTION_TICK.
        val _ = composeRule.onNodeWithTag("tab_b").performClick()
        composeRule.waitForIdle()
        assertEquals("b", selectedTab)
        assertEquals(listOf(selectionTick), recordingView.performedConstants)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK, UiInteractionSound.TAB_SWITCH), sounds)

        // Re-tapping already selected tab_b suppresses both sound and haptic.
        val _ = composeRule.onNodeWithTag("tab_b").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(selectionTick), recordingView.performedConstants)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK, UiInteractionSound.TAB_SWITCH), sounds)

        // Disabling LocalHapticsEnabled suppresses haptic while preserving audio and tab selection.
        composeRule.runOnUiThread { hapticsEnabled = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("tab_a").performClick()
        composeRule.waitForIdle()
        assertEquals("a", selectedTab)
        assertEquals(listOf(selectionTick), recordingView.performedConstants)
        assertEquals(
            listOf(
                UiInteractionSound.SELECTION_TICK,
                UiInteractionSound.TAB_SWITCH,
                UiInteractionSound.TAB_SWITCH,
            ),
            sounds,
        )
    }

    @Test
    fun audioCombinedClickable_defaultsSilentAndDispatchesOptInHapticHonoringLocalHapticsEnabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val recordingView = RecordingHapticView(app)
        val sounds = mutableListOf<UiInteractionSound>()
        var hapticsEnabled by mutableStateOf(true)
        var taps = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalView provides recordingView,
                LocalHapticsEnabled provides hapticsEnabled,
                LocalUiAudioFeedback provides { sounds += it },
            ) {
                Column {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .audioCombinedClickable(
                                onClickLabel = "Default action",
                                onClick = { taps++ },
                            )
                            .testTag("combined_default"),
                    )
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .audioCombinedClickable(
                                onClickLabel = "Haptic action",
                                onLongClickLabel = "Long haptic action",
                                onLongClick = { taps += 10 },
                                hapticEffect = HapticEffect.CHIP_TAP,
                                onClick = { taps++ },
                            )
                            .testTag("combined_haptic"),
                    )
                }
            }
        }

        val chipTap = LinkpointHaptics.resolveConstant(HapticEffect.CHIP_TAP)

        // Default emits zero haptics.
        val _ = composeRule.onNodeWithTag("combined_default").performClick()
        composeRule.waitForIdle()
        assertEquals(1, taps)
        assertEquals(emptyList<Int>(), recordingView.performedConstants)

        // Opt-in emits CHIP_TAP.
        val _ = composeRule.onNodeWithTag("combined_haptic").performClick()
        composeRule.waitForIdle()
        assertEquals(2, taps)
        assertEquals(listOf(chipTap), recordingView.performedConstants)

        // LocalHapticsEnabled = false suppresses haptic while keeping click + audio.
        composeRule.runOnUiThread { hapticsEnabled = false }
        composeRule.waitForIdle()
        val soundsBeforeOff = sounds.size
        val _ = composeRule.onNodeWithTag("combined_haptic").performClick()
        composeRule.waitForIdle()
        assertEquals(3, taps)
        assertEquals(soundsBeforeOff + 1, sounds.size)
        assertEquals(listOf(chipTap), recordingView.performedConstants)
    }

    @Test
    fun pipBoyInventoryTerminal_emitsExpectedHapticsAcrossThumbTabsCommandsInspectorToggleAndActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val recordingView = RecordingHapticView(app)
        var hapticsEnabled by mutableStateOf(true)

        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000201")
        val folderId = UUID.fromString("00000000-0000-4000-8000-000000000210")
        val item = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000201"),
            parentId = folderId,
            name = "PipBoy Jacket",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 5,
            description = "Vault coat",
            assetId = null,
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY,
        )
        setSessionConnected(host.session, true)
        setSessionInventory(
            host.session,
            InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    folderId to InventoryFolder(folderId, rootId, "Gear Locker", -1, 1),
                ),
                items = linkedMapOf(folderId to listOf(item)),
                loaded = setOf(rootId, folderId),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            CompositionLocalProvider(
                LocalView provides recordingView,
                LocalHapticsEnabled provides hapticsEnabled,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val selectionTick = LinkpointHaptics.resolveConstant(HapticEffect.SELECTION_TICK)
        val chipTap = LinkpointHaptics.resolveConstant(HapticEffect.CHIP_TAP)

        // 1. Thumb tabs: switching to RECENT emits SELECTION_TICK; re-tapping RECENT emits nothing.
        val _ = composeRule.onNodeWithTag("inventory_tab_recent").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(selectionTick), recordingView.performedConstants)

        val _ = composeRule.onNodeWithTag("inventory_tab_recent").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(selectionTick), recordingView.performedConstants)

        // Switch back to ALL.
        val _ = composeRule.onNodeWithTag("inventory_tab_all").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(selectionTick, selectionTick), recordingView.performedConstants)

        // 2. PipBoyCommandButton ([FIND]) emits CHIP_TAP.
        recordingView.performedConstants.clear()
        val _ = composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(chipTap), recordingView.performedConstants)

        // 3. Navigate into folder and select item, then tap inspector toggle and inspector action.
        val _ = composeRule.onNodeWithText("Gear Locker").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("PipBoy Jacket").performClick()
        composeRule.waitForIdle()

        recordingView.performedConstants.clear()
        val _ = composeRule.onNodeWithTag("inventory_pipboy_inspector_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(chipTap), recordingView.performedConstants)

        // Expand inspector back to access action buttons, then click [WEAR].
        val _ = composeRule.onNodeWithTag("inventory_pipboy_inspector_toggle").performClick()
        composeRule.waitForIdle()
        recordingView.performedConstants.clear()
        val _ = composeRule.onNodeWithTag("inventory_pipboy_action_wear").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(chipTap), recordingView.performedConstants)

        // 4. LocalHapticsEnabled = false suppresses haptics across PipBoy inventory controls.
        composeRule.runOnUiThread { hapticsEnabled = false }
        composeRule.waitForIdle()
        recordingView.performedConstants.clear()
        val _ = composeRule.onNodeWithTag("inventory_tab_worn").performClick()
        val _ = composeRule.onNodeWithTag("inventory_pipboy_find_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<Int>(), recordingView.performedConstants)
    }

    @Test
    fun themedSegmentedSubViewBarAndHairlineChipTab_dispatchExpectedHapticsAndSuppressRetap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val recordingView = RecordingHapticView(app)
        var hapticsEnabled by mutableStateOf(true)
        var selectedSubView by mutableStateOf("nearby")
        var hairlineSelected by mutableStateOf(false)
        var clickableChipTaps = 0
        val entries = listOf(
            SubViewEntry(id = "nearby", label = "Nearby"),
            SubViewEntry(id = "ims", label = "IMs"),
            SubViewEntry(id = "groups", label = "Groups"),
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalView provides recordingView,
                LocalHapticsEnabled provides hapticsEnabled,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val selectableInteraction = remember { MutableInteractionSource() }
                    val clickableInteraction = remember { MutableInteractionSource() }
                    Column {
                        ThemedSegmentedSubViewBar(
                            entries = entries,
                            selectedId = selectedSubView,
                            onSelect = { selectedSubView = it },
                        )
                        ThemedHairlineChipTab(
                            onClick = { hairlineSelected = !hairlineSelected },
                            label = { Text("Selectable") },
                            modifier = Modifier.testTag("hairline_selectable"),
                            selected = hairlineSelected,
                            enabled = true,
                            playInteractionSound = true,
                            leadingIcon = null,
                            interactionSource = selectableInteraction,
                            tokens = resolveHairlineChipTabTokens(hairlineSelected, true, look, cs),
                            minTouchTarget = 48.dp,
                            horizontalPadding = 12.dp,
                            verticalPadding = 8.dp,
                        )
                        ThemedHairlineChipTab(
                            onClick = { clickableChipTaps++ },
                            label = { Text("Clickable") },
                            modifier = Modifier.testTag("hairline_clickable"),
                            selected = null,
                            enabled = true,
                            playInteractionSound = true,
                            leadingIcon = null,
                            interactionSource = clickableInteraction,
                            tokens = resolveHairlineChipTabTokens(null, true, look, cs),
                            minTouchTarget = 48.dp,
                            horizontalPadding = 12.dp,
                            verticalPadding = 8.dp,
                        )
                    }
                }
            }
        }

        val selectionTick = LinkpointHaptics.resolveConstant(HapticEffect.SELECTION_TICK)
        val chipTap = LinkpointHaptics.resolveConstant(HapticEffect.CHIP_TAP)

        // Switching segmented tab emits SELECTION_TICK; re-tapping active tab emits nothing.
        val _ = composeRule.onNodeWithTag("subview_tab_ims").performClick()
        composeRule.waitForIdle()
        assertEquals("ims", selectedSubView)
        assertEquals(listOf(selectionTick), recordingView.performedConstants)

        val _ = composeRule.onNodeWithTag("subview_tab_ims").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(selectionTick), recordingView.performedConstants)

        // Selectable ThemedHairlineChipTab emits SELECTION_TICK.
        recordingView.performedConstants.clear()
        val _ = composeRule.onNodeWithTag("hairline_selectable").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(selectionTick), recordingView.performedConstants)

        // Clickable ThemedHairlineChipTab emits CHIP_TAP.
        recordingView.performedConstants.clear()
        val _ = composeRule.onNodeWithTag("hairline_clickable").performClick()
        composeRule.waitForIdle()
        assertEquals(1, clickableChipTaps)
        assertEquals(listOf(chipTap), recordingView.performedConstants)

        // LocalHapticsEnabled = false suppresses all haptics.
        composeRule.runOnUiThread { hapticsEnabled = false }
        composeRule.waitForIdle()
        recordingView.performedConstants.clear()
        val _ = composeRule.onNodeWithTag("subview_tab_groups").performClick()
        val _ = composeRule.onNodeWithTag("hairline_selectable").performClick()
        val _ = composeRule.onNodeWithTag("hairline_clickable").performClick()
        composeRule.waitForIdle()
        assertEquals("groups", selectedSubView)
        assertEquals(2, clickableChipTaps)
        assertEquals(emptyList<Int>(), recordingView.performedConstants)
    }

    @Test
    fun worldTouchCockpit_emitsHapticsForTabsDriveControlsCameraActionsAndHonorsLocalHapticsEnabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val recordingView = RecordingHapticView(app)
        var hapticsEnabled by mutableStateOf(true)
        val cameraRig = CameraRig()
        var presentationState by mutableStateOf(
            ExternalPresentationState(
                availableDisplays = listOf(
                    ExternalPresentationDisplay(
                        displayId = 7,
                        name = "Pip-Boy Display",
                        widthPx = 1920,
                        heightPx = 1080,
                        refreshRateHz = 60f,
                    ),
                ),
                theaterModeEnabled = true,
                activeDisplayId = 7,
                activeDisplayName = "Pip-Boy Display",
                activeDisplayWidthPx = 1920,
                activeDisplayHeightPx = 1080,
                showWornHudsOnExternalDisplay = false,
                externalSurfaceReady = true,
            ),
        )
        var driveState by mutableStateOf(
            TouchCockpitDriveState(
                isConnected = true,
                isSeated = false,
                isFlying = false,
                alwaysRun = false,
                parcelAllowsFly = true,
                rlvaCanFly = true,
                rlvaCanAlwaysRun = true,
                rlvaCanSitGround = true,
                rlvaCanUnsit = true,
                inputEnabled = true,
            ),
        )
        var exitCount = 0
        var standCount = 0
        var sitCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalView provides recordingView,
                LocalHapticsEnabled provides hapticsEnabled,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    WorldTouchCockpit(
                        presentationState = presentationState,
                        cameraRig = cameraRig,
                        bodyYawRadiansProvider = { 0f },
                        onToggleShowWornHuds = { show ->
                            presentationState = presentationState.copy(showWornHudsOnExternalDisplay = show)
                        },
                        onExitTheaterMode = { exitCount++ },
                        chatContent = { Text("Chat") },
                        radarContent = { Text("Radar") },
                        inventoryContent = { Text("Inventory") },
                        phototoolsContent = { Text("Phototools") },
                        driveState = driveState,
                        driveCallbacks = TouchCockpitDriveCallbacks(
                            onToggleFly = { driveState = driveState.copy(isFlying = !driveState.isFlying) },
                            onToggleAlwaysRun = { driveState = driveState.copy(alwaysRun = !driveState.alwaysRun) },
                            onSitOnGround = { sitCount++ },
                            onStandUp = { standCount++ },
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val selectionTick = LinkpointHaptics.resolveConstant(HapticEffect.SELECTION_TICK)
        val chipTap = LinkpointHaptics.resolveConstant(HapticEffect.CHIP_TAP)
        val toggleOn = LinkpointHaptics.resolveConstant(HapticEffect.TOGGLE_ON)
        val toggleOff = LinkpointHaptics.resolveConstant(HapticEffect.TOGGLE_OFF)

        // Tab switch emits SELECTION_TICK; re-tapping active tab emits nothing.
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_tab_chat").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(selectionTick), recordingView.performedConstants)
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_tab_chat").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(selectionTick), recordingView.performedConstants)

        // Return to trackpad tab.
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_tab_trackpad").performClick()
        composeRule.waitForIdle()

        // Drive & posture controls: Fly ON -> OFF, Always Run ON -> OFF, Sit CHIP_TAP.
        recordingView.performedConstants.clear()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_fly_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_fly_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_always_run_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_always_run_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_sit_ground").performClick()
        composeRule.waitForIdle()
        assertEquals(1, sitCount)
        assertEquals(listOf(toggleOn, toggleOff, toggleOn, toggleOff, chipTap), recordingView.performedConstants)

        // Camera control button emits CHIP_TAP.
        recordingView.performedConstants.clear()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_zoom_in").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(chipTap), recordingView.performedConstants)

        // Seated Stand Up button emits CHIP_TAP.
        composeRule.runOnUiThread { driveState = driveState.copy(isSeated = true) }
        composeRule.waitForIdle()
        recordingView.performedConstants.clear()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_stand_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, standCount)
        assertEquals(listOf(chipTap), recordingView.performedConstants)

        // Header HUD toggle emits TOGGLE_ON, Exit emits CHIP_TAP.
        recordingView.performedConstants.clear()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_hud_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_exit_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, exitCount)
        assertEquals(listOf(toggleOn, chipTap), recordingView.performedConstants)

        // Disabling LocalHapticsEnabled suppresses all cockpit haptics while preserving callbacks.
        composeRule.runOnUiThread { hapticsEnabled = false }
        composeRule.waitForIdle()
        recordingView.performedConstants.clear()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_tab_radar").performClick()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_stand_button").performClick()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_exit_button").performClick()
        composeRule.waitForIdle()
        assertEquals(2, standCount)
        assertEquals(2, exitCount)
        assertEquals(emptyList<Int>(), recordingView.performedConstants)
    }

    @Test
    fun pipBoyTerminalLogRow_emitsChipTapAndHonorsLocalHapticsEnabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val recordingView = RecordingHapticView(app)
        val sounds = mutableListOf<UiInteractionSound>()
        var hapticsEnabled by mutableStateOf(true)
        var actionOpens = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalView provides recordingView,
                LocalHapticsEnabled provides hapticsEnabled,
                LocalUiAudioFeedback provides { sounds += it },
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    PipBoyTerminalLogRow(
                        formattedTime = "12:34",
                        highlightedSender = AnnotatedString("Vault Dweller"),
                        senderColor = Color.Green,
                        isOutgoing = false,
                        isHistorical = false,
                        isKeywordMatch = false,
                        isActiveSearchMessage = false,
                        containerColor = Color.Black,
                        borderColor = Color.Green,
                        keywordAlertStateA11y = "Alert",
                        messageActionLabel = "Open message actions",
                        rowTestTag = "pipboy_log_row",
                        actionsRowTestTag = "pipboy_log_row_actions",
                        onOpenActions = { actionOpens++ },
                    ) {
                        Text("Signal clear.")
                    }
                }
            }
        }

        val chipTap = LinkpointHaptics.resolveConstant(HapticEffect.CHIP_TAP)

        // Tapping the log row actions target emits CHIP_TAP + BUTTON_TAP audio.
        val _ = composeRule.onNodeWithTag("pipboy_log_row_actions").performClick()
        composeRule.waitForIdle()
        assertEquals(1, actionOpens)
        assertEquals(listOf(chipTap), recordingView.performedConstants)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), sounds)

        // LocalHapticsEnabled = false suppresses haptic while keeping action callback and audio.
        composeRule.runOnUiThread { hapticsEnabled = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pipboy_log_row_actions").performClick()
        composeRule.waitForIdle()
        assertEquals(2, actionOpens)
        assertEquals(listOf(chipTap), recordingView.performedConstants)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP, UiInteractionSound.BUTTON_TAP), sounds)
    }
}
