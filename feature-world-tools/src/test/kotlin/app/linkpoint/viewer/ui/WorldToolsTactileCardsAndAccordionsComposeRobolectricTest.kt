package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.DanceDeckState
import app.linkpoint.core.tools.DanceQueueItem
import app.linkpoint.core.tools.SyncedGroupDanceState
import app.linkpoint.viewer.audio.BeatClockSnapshot
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.RoundedTactileBevelElement
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Compose Robolectric tests verifying Skeuomorph press depression
 * (`bevelRaised = false` while pressed) and active/expanded bevel inversion
 * (`bevelRaised = false` while expanded or playing) on migrated World Tools cards
 * and accordions.
 */
@RunWith(RobolectricTestRunner::class)
class WorldToolsTactileCardsAndAccordionsComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureWorldToolsR.string.material_editor_alpha_rendering
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    private fun collectSubtreeModifiers(rootLayoutInfo: LayoutInfo): List<Modifier> {
        val modifiers = mutableListOf<Modifier>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(rootLayoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (info in current.getModifierInfo()) {
                modifiers.add(info.modifier)
            }
            val childrenMethod = runCatching { current.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: runCatching { current.javaClass.getMethod("getChildren") }.getOrNull()
            val children = childrenMethod?.let { runCatching { it.invoke(current) as? List<*> }.getOrNull() }.orEmpty()
            for (child in children) {
                if (child is LayoutInfo) {
                    queue.add(child)
                }
            }
        }
        return modifiers
    }

    private fun firstBevelForTag(tag: String): RoundedTactileBevelElement {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
        val _ = node.assertExists()
        return collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo)
            .filterIsInstance<RoundedTactileBevelElement>()
            .first()
    }

    @Test
    fun materialUvTransformsAccordionDepressesOnPressAndInvertsWhileExpanded() {
        var expanded by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                Box(modifier = Modifier.width(360.dp)) {
                    MaterialUvTransformsCard(
                        draft = MaterialEditorDraft(),
                        expanded = expanded,
                        selectedSlot = MaterialEditorTextureSlot.BASE_COLOR,
                        enabled = true,
                        onToggleExpanded = { expanded = !expanded },
                        onSelectSlot = {},
                        onDraftChange = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val toggle = composeRule.onNodeWithTag("material_editor_uv_toggle")
        assertTrue("Collapsed UV accordion must start raised", firstBevelForTag("material_editor_uv_card").raised)

        val _ = toggle.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertFalse("UV accordion must depress bevel while pressed", firstBevelForTag("material_editor_uv_card").raised)

        val _ = toggle.performTouchInput { up() }
        composeRule.waitForIdle()
        assertTrue("Releasing toggle must expand UV accordion", expanded)
        assertFalse("Expanded UV accordion must invert bevel to sunken", firstBevelForTag("material_editor_uv_card").raised)

        val _ = toggle.performTouchInput { down(center) }
        composeRule.waitForIdle()
        val _ = toggle.performTouchInput { up() }
        composeRule.waitForIdle()
        assertFalse("Second tap must collapse UV accordion", expanded)
        assertTrue("Collapsed UV accordion must restore raised bevel", firstBevelForTag("material_editor_uv_card").raised)
    }

    @Test
    fun danceDeckQueueRowsInvertBevelWhenPlayingAndDepressOnPress() {
        val playingAssetId = UUID.fromString("00000000-0000-0000-0000-000000000101")
        val idleAssetId = UUID.fromString("00000000-0000-0000-0000-000000000102")
        val playingItem = DanceQueueItem(
            itemId = UUID.fromString("00000000-0000-0000-0000-000000000201"),
            assetId = playingAssetId,
            name = "Salsa Groove",
        )
        val idleItem = DanceQueueItem(
            itemId = UUID.fromString("00000000-0000-0000-0000-000000000202"),
            assetId = idleAssetId,
            name = "Waltz Drift",
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                Column(
                    modifier = Modifier
                        .width(360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    AoDanceDeckPane(
                        beatClock = BeatClockSnapshot(),
                        danceDeck = DanceDeckState(
                            queue = listOf(playingItem, idleItem),
                            activeIndex = 0,
                            isPlaying = true,
                            activePlayingAssetId = playingAssetId,
                            activePlayingName = playingItem.name,
                        ),
                        syncedDance = SyncedGroupDanceState(),
                        activePreviewAnimId = null,
                        onTapTempo = {},
                        onClearManualTempo = {},
                        onSelectBarInterval = {},
                        onTogglePlayback = {},
                        onStartSyncedGroup = {},
                        onOpenInviteNearby = {},
                        onAcceptSyncInvite = {},
                        onDeclineSyncInvite = {},
                        onLeaveSyncedGroup = {},
                        onAddDance = {},
                        onPlayDanceNow = {},
                        onTogglePreviewDance = { _, _ -> },
                        onMoveDance = { _, _ -> },
                        onRemoveDance = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        if (composeRule.onAllNodesWithTag("ao_dance_row_$idleAssetId", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) {
            val _ = composeRule.onNodeWithTag("ao_dance_queue_accordion_header").performScrollTo().performClick()
            composeRule.waitForIdle()
        }

        val playingRowTag = "ao_dance_row_$playingAssetId"
        val idleRowTag = "ao_dance_row_$idleAssetId"
        val idlePlayNode = composeRule.onNodeWithTag("ao_dance_play_$idleAssetId").performScrollTo()

        assertFalse("Playing dance row must invert bevel to sunken", firstBevelForTag(playingRowTag).raised)
        assertTrue("Idle dance row must start raised", firstBevelForTag(idleRowTag).raised)

        val _ = idlePlayNode.performTouchInput { down(center) }
        composeRule.mainClock.advanceTimeBy(150L)
        composeRule.waitForIdle()
        assertFalse("Idle dance row must depress bevel while pressed", firstBevelForTag(idleRowTag).raised)

        val _ = idlePlayNode.performTouchInput { cancel() }
        composeRule.waitForIdle()
        assertTrue("Idle dance row must restore raised bevel on cancel", firstBevelForTag(idleRowTag).raised)
    }
}
