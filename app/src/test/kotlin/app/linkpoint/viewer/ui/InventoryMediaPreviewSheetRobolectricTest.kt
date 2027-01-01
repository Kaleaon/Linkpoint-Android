package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.BundledAnims
import app.linkpoint.core.scene.KeyframeAnim
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.InventorySoundPreviewPlayResult
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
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
import java.util.UUID
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
class InventoryMediaPreviewSheetRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun soundPreviewSheetShowsDurationStatusControlsAnd48dpTouchTargets() {
        var localClicks = 0
        var worldClicks = 0
        var stopClicks = 0
        var moreClicks = 0

        composeRule.setContent {
            MaterialTheme {
                InventoryMediaPreviewSheetContent(
                    title = "Wind Chimes Ambient",
                    subtitle = buildPreviewMetadataSubtitle(
                        typeLabel = "Sound",
                        permissionSummary = "Copy · Mod · Trans",
                        durationMs = 6_000L,
                    ),
                    kind = InventoryMediaPreviewKind.SOUND,
                    soundLoadState = SoundAssetLoadState.Ready(6_000L),
                    playbackNotice = PreviewPlaybackNotice.LOCAL_SOUND,
                    canPlayLocally = true,
                    canPlayInWorld = true,
                    canStop = true,
                    onPlayLocally = { localClicks++ },
                    onPlayInWorld = { worldClicks++ },
                    onStop = { stopClicks++ },
                    onRetryLoad = {},
                    onAddToAo = null,
                    onMoreActions = { moreClicks++ },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("inventory_preview_title").assertTextContains("Wind Chimes Ambient")
        val _ = composeRule.onNodeWithTag("inventory_preview_subtitle").assertTextContains("0:06", substring = true)
        val _ = composeRule.onNodeWithTag("inventory_preview_status_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_preview_add_to_ao").assertDoesNotExist()

        val playLocal = composeRule.onNodeWithTag("inventory_preview_play_local")
        val _ = playLocal.assertHeightIsAtLeast(48.dp)
        val _ = playLocal.performClick()

        val playWorld = composeRule.onNodeWithTag("inventory_preview_play_world")
        val _ = playWorld.assertHeightIsAtLeast(48.dp)
        val _ = playWorld.performClick()

        val stopBtn = composeRule.onNodeWithTag("inventory_preview_stop")
        val _ = stopBtn.assertHeightIsAtLeast(48.dp)
        val _ = stopBtn.performClick()

        val moreRow = composeRule.onNodeWithTag("inventory_preview_more_actions")
        val _ = moreRow.assertHeightIsAtLeast(48.dp)
        val _ = moreRow.performClick()

        assertEquals(1, localClicks)
        assertEquals(1, worldClicks)
        assertEquals(1, stopClicks)
        assertEquals(1, moreClicks)
    }

    @Test
    fun soundPreviewSheetDisplaysLoadingAndRetryControlOnFailure() {
        var retries = 0
        var loadState by mutableStateOf<SoundAssetLoadState>(SoundAssetLoadState.Loading)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MaterialTheme {
                InventoryMediaPreviewSheetContent(
                    title = "Rainforest Canopy Loop",
                    subtitle = "Sound · Copy",
                    kind = InventoryMediaPreviewKind.SOUND,
                    soundLoadState = loadState,
                    playbackNotice = PreviewPlaybackNotice.NONE,
                    canPlayLocally = loadState is SoundAssetLoadState.Ready,
                    canPlayInWorld = true,
                    canStop = false,
                    onPlayLocally = {},
                    onPlayInWorld = {},
                    onStop = {},
                    onRetryLoad = { retries++ },
                    onAddToAo = null,
                    onMoreActions = {},
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()

        val _ = composeRule.onNodeWithTag("inventory_preview_loading").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_preview_play_local").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("inventory_preview_stop").assertIsNotEnabled()

        composeRule.runOnUiThread {
            loadState = SoundAssetLoadState.Failed("HTTP 503")
        }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_preview_error").assertIsDisplayed()
        val retryBtn = composeRule.onNodeWithTag("inventory_preview_retry")
        val _ = retryBtn.assertIsDisplayed()
        val _ = retryBtn.assertHeightIsAtLeast(48.dp)
        val _ = retryBtn.performClick()
        assertEquals(1, retries)
    }

    @Test
    fun animationPreviewSheetPlaysLocallyAndCleansUpOnStopAndDismiss() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfAvatarId = UUID.randomUUID()
        val animAssetId = UUID.randomUUID()
        val animItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Victory Dance",
            description = "",
            assetId = animAssetId,
            assetType = InventoryActionLogic.ASSET_ANIMATION,
            invType = 19,
            flags = 0,
            ownerMask = 0x7FFF_FFFFL,
        )
        var showSheet by mutableStateOf(true)
        var aoAdded = false

        composeRule.setContent {
            MaterialTheme {
                if (showSheet) {
                    InventoryMediaPreviewSheet(
                        item = animItem,
                        inv = InventoryState(),
                        host = app.host,
                        onDismiss = { showSheet = false },
                        onOpenMoreActions = {},
                        onAddAnimationToAo = { aoAdded = true },
                        selfAvatarIdOverride = selfAvatarId,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val addToAo = composeRule.onNodeWithTag("inventory_preview_add_to_ao")
        val _ = addToAo.assertIsDisplayed()
        val _ = addToAo.assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("inventory_preview_stop").assertIsNotEnabled()

        // Tap Play Locally: sets local-only animation overlay in SceneStore without network traffic.
        val _ = composeRule.onNodeWithTag("inventory_preview_play_local").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(animAssetId, app.host.session.scene.localPreviewAnimation(selfAvatarId))
        val _ = composeRule.onNodeWithTag("inventory_preview_stop").assertIsEnabled()

        // Tap Stop: clears local-only animation overlay and disables Stop again.
        val _ = composeRule.onNodeWithTag("inventory_preview_stop").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertNull(app.host.session.scene.localPreviewAnimation(selfAvatarId))
        val _ = composeRule.onNodeWithTag("inventory_preview_stop").assertIsNotEnabled()

        // Play locally again and then dismiss the sheet: DisposableEffect clears the overlay.
        val _ = composeRule.onNodeWithTag("inventory_preview_play_local").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(animAssetId, app.host.session.scene.localPreviewAnimation(selfAvatarId))

        val _ = addToAo.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(aoAdded)
        assertNull(app.host.session.scene.localPreviewAnimation(selfAvatarId))
    }

    @Test
    fun soundPreviewSuppressesButtonTapOnPlayAndActiveStopWhileSecondaryRowEmitsTap() {
        val captured = mutableListOf<UiInteractionSound>()
        var playbackNotice by mutableStateOf(PreviewPlaybackNotice.LOCAL_SOUND)

        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    InventoryMediaPreviewSheetContent(
                        title = "Ocean Surf Loop",
                        subtitle = "Sound · 0:08",
                        kind = InventoryMediaPreviewKind.SOUND,
                        soundLoadState = SoundAssetLoadState.Ready(8_000L),
                        playbackNotice = playbackNotice,
                        canPlayLocally = true,
                        canPlayInWorld = true,
                        canStop = playbackNotice == PreviewPlaybackNotice.LOCAL_SOUND,
                        onPlayLocally = {},
                        onPlayInWorld = {},
                        onStop = {},
                        onRetryLoad = {},
                        onAddToAo = null,
                        onMoreActions = {},
                    )
                }
            }
        }

        // Play locally, Play in world, and Stop while local sound preview is active emit zero BUTTON_TAP.
        val _ = composeRule.onNodeWithTag("inventory_preview_play_local").performClick()
        val _ = composeRule.onNodeWithTag("inventory_preview_play_world").performClick()
        val _ = composeRule.onNodeWithTag("inventory_preview_stop").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<UiInteractionSound>(), captured)

        // Secondary action row emits BUTTON_TAP.
        val _ = composeRule.onNodeWithTag("inventory_preview_more_actions").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), captured)

        // Once local sound preview is idle, Stop is disabled and emits no BUTTON_TAP.
        captured.clear()
        composeRule.runOnUiThread {
            playbackNotice = PreviewPlaybackNotice.NONE
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_preview_stop").assertIsNotEnabled()
        assertEquals(emptyList<UiInteractionSound>(), captured)
    }

    @Test
    fun animationPreviewKeepsButtonTapOnPlayStopAddToAoAndMoreActions() {
        val captured = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    InventoryMediaPreviewSheetContent(
                        title = "Salute",
                        subtitle = "Animation",
                        kind = InventoryMediaPreviewKind.ANIMATION,
                        soundLoadState = SoundAssetLoadState.Ready(0L),
                        playbackNotice = PreviewPlaybackNotice.LOCAL_ANIMATION,
                        canPlayLocally = true,
                        canPlayInWorld = true,
                        canStop = true,
                        onPlayLocally = {},
                        onPlayInWorld = {},
                        onStop = {},
                        onRetryLoad = {},
                        onAddToAo = {},
                        onMoreActions = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("inventory_preview_play_local").performClick()
        val _ = composeRule.onNodeWithTag("inventory_preview_play_world").performClick()
        val _ = composeRule.onNodeWithTag("inventory_preview_stop").performClick()
        val _ = composeRule.onNodeWithTag("inventory_preview_add_to_ao").performClick()
        val _ = composeRule.onNodeWithTag("inventory_preview_more_actions").performClick()
        composeRule.waitForIdle()

        assertEquals(
            List(5) { UiInteractionSound.BUTTON_TAP },
            captured,
        )
    }

    @Test
    fun soundPreviewDisplaysInlineWarningForEveryFailureNoticeAndDisablesStop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val cases = listOf(
            InventorySoundPreviewPlayResult.MUTED to R.string.inventory_preview_status_sound_muted,
            InventorySoundPreviewPlayResult.VOICE_OR_CALL_ACTIVE to R.string.inventory_preview_status_voice_or_call_active,
            InventorySoundPreviewPlayResult.SYSTEM_POLICY_BLOCKED to R.string.inventory_preview_status_system_policy_blocked,
            InventorySoundPreviewPlayResult.AUDIO_FOCUS_DENIED to R.string.inventory_preview_status_audio_focus_denied,
            InventorySoundPreviewPlayResult.ASSET_UNAVAILABLE to R.string.inventory_preview_status_asset_unavailable,
            InventorySoundPreviewPlayResult.APP_BACKGROUNDED to R.string.inventory_preview_status_playback_failed,
            InventorySoundPreviewPlayResult.PLAYBACK_FAILED to R.string.inventory_preview_status_playback_failed,
        )
        assertEquals(PreviewPlaybackNotice.NONE, InventorySoundPreviewPlayResult.STARTED.toPlaybackNotice())

        var notice by mutableStateOf(PreviewPlaybackNotice.NONE)
        composeRule.setContent {
            MaterialTheme {
                InventoryMediaPreviewSheetContent(
                    title = "Temple Bell",
                    subtitle = "Sound · 0:04",
                    kind = InventoryMediaPreviewKind.SOUND,
                    soundLoadState = SoundAssetLoadState.Ready(4_000L),
                    playbackNotice = notice,
                    canPlayLocally = true,
                    canPlayInWorld = true,
                    canStop = notice == PreviewPlaybackNotice.LOCAL_SOUND,
                    onPlayLocally = {},
                    onPlayInWorld = {},
                    onStop = {},
                    onRetryLoad = {},
                    onAddToAo = null,
                    onMoreActions = {},
                )
            }
        }

        for ((result, expectedStringRes) in cases) {
            composeRule.runOnUiThread {
                notice = result.toPlaybackNotice()
            }
            composeRule.waitForIdle()
            val expectedText = app.getString(expectedStringRes)
            val _ = composeRule.onNodeWithTag("inventory_preview_status_pill").assertIsDisplayed()
            val _ = composeRule.onNodeWithText(expectedText).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("inventory_preview_stop").assertIsNotEnabled()
        }
    }

    @Test
    fun soundPreviewStopDisabledAfterWorldSoundAndEnabledOnlyWhenLocalSoundActive() {
        var notice by mutableStateOf(PreviewPlaybackNotice.NONE)
        var canStop by mutableStateOf(false)

        composeRule.setContent {
            MaterialTheme {
                InventoryMediaPreviewSheetContent(
                    title = "Thunder Clap",
                    subtitle = "Sound · 0:03",
                    kind = InventoryMediaPreviewKind.SOUND,
                    soundLoadState = SoundAssetLoadState.Ready(3_000L),
                    playbackNotice = notice,
                    canPlayLocally = true,
                    canPlayInWorld = true,
                    canStop = canStop,
                    onPlayLocally = {},
                    onPlayInWorld = {},
                    onStop = {},
                    onRetryLoad = {},
                    onAddToAo = null,
                    onMoreActions = {},
                )
            }
        }

        // Idle -> Stop disabled
        val _ = composeRule.onNodeWithTag("inventory_preview_stop").assertIsNotEnabled()

        // World sound triggered -> status pill shown, Stop remains disabled (one-shot packet)
        composeRule.runOnUiThread {
            notice = PreviewPlaybackNotice.WORLD_SOUND
            canStop = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_preview_status_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_preview_stop").assertIsNotEnabled()

        // Local sound active -> Stop enabled
        composeRule.runOnUiThread {
            notice = PreviewPlaybackNotice.LOCAL_SOUND
            canStop = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_preview_stop").assertIsEnabled()

        // Local sound completed -> status pill gone and Stop disabled
        composeRule.runOnUiThread {
            notice = PreviewPlaybackNotice.NONE
            canStop = false
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_preview_status_pill").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("inventory_preview_stop").assertIsNotEnabled()
    }

    @Test
    fun soundPreviewKeepsActionButtonVerticalPositionStableAcrossAllStatusTransitions() {
        var loadState by mutableStateOf<SoundAssetLoadState>(SoundAssetLoadState.Loading)
        var notice by mutableStateOf(PreviewPlaybackNotice.NONE)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MaterialTheme {
                InventoryMediaPreviewSheetContent(
                    title = "Harbor Foghorn",
                    subtitle = "Sound · 0:05",
                    kind = InventoryMediaPreviewKind.SOUND,
                    soundLoadState = loadState,
                    playbackNotice = notice,
                    canPlayLocally = loadState is SoundAssetLoadState.Ready,
                    canPlayInWorld = true,
                    canStop = notice == PreviewPlaybackNotice.LOCAL_SOUND,
                    onPlayLocally = {},
                    onPlayInWorld = {},
                    onStop = {},
                    onRetryLoad = {},
                    onAddToAo = null,
                    onMoreActions = {},
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()

        val initialLocalTop = composeRule.onNodeWithTag("inventory_preview_play_local").getUnclippedBoundsInRoot().top
        val initialWorldTop = composeRule.onNodeWithTag("inventory_preview_play_world").getUnclippedBoundsInRoot().top
        val initialStopTop = composeRule.onNodeWithTag("inventory_preview_stop").getUnclippedBoundsInRoot().top

        val transitions: List<Pair<SoundAssetLoadState, PreviewPlaybackNotice>> = listOf(
            SoundAssetLoadState.Ready(5_000L) to PreviewPlaybackNotice.NONE,
            SoundAssetLoadState.Failed("HTTP 503") to PreviewPlaybackNotice.NONE,
            SoundAssetLoadState.Ready(5_000L) to PreviewPlaybackNotice.LOCAL_SOUND,
            SoundAssetLoadState.Ready(5_000L) to PreviewPlaybackNotice.PLAYBACK_FAILED,
            SoundAssetLoadState.Ready(5_000L) to PreviewPlaybackNotice.WORLD_SOUND,
            SoundAssetLoadState.Ready(5_000L) to PreviewPlaybackNotice.NONE,
        )

        for ((nextLoadState, nextNotice) in transitions) {
            composeRule.runOnUiThread {
                loadState = nextLoadState
                notice = nextNotice
            }
            composeRule.mainClock.advanceTimeByFrame()

            assertEquals(
                "Play Locally Y shifted for ($nextLoadState, $nextNotice)",
                initialLocalTop,
                composeRule.onNodeWithTag("inventory_preview_play_local").getUnclippedBoundsInRoot().top,
            )
            assertEquals(
                "Play in World Y shifted for ($nextLoadState, $nextNotice)",
                initialWorldTop,
                composeRule.onNodeWithTag("inventory_preview_play_world").getUnclippedBoundsInRoot().top,
            )
            assertEquals(
                "Stop Y shifted for ($nextLoadState, $nextNotice)",
                initialStopTop,
                composeRule.onNodeWithTag("inventory_preview_stop").getUnclippedBoundsInRoot().top,
            )
        }
    }

    @Test
    fun worldSoundNoticeDurationClampsBoundsAndUsesFallbackWhenZero() {
        assertEquals(WORLD_SOUND_NOTICE_FALLBACK_MS, worldSoundNoticeDurationMs(0L))
        assertEquals(WORLD_SOUND_NOTICE_FALLBACK_MS, worldSoundNoticeDurationMs(-100L))
        assertEquals(WORLD_SOUND_NOTICE_MIN_MS, worldSoundNoticeDurationMs(300L))
        assertEquals(4_200L, worldSoundNoticeDurationMs(4_200L))
        assertEquals(WORLD_SOUND_NOTICE_MAX_MS, worldSoundNoticeDurationMs(25_000L))
    }

    @Test
    fun worldSoundNoticeAutoClearsAfterDurationAndResetsTimerOnRapidRetap() {
        val soundId = UUID.randomUUID()
        var notice by mutableStateOf(PreviewPlaybackNotice.NONE)
        var triggerNonce by mutableIntStateOf(0)

        composeRule.setContent {
            MaterialTheme {
                WorldSoundNoticeAutoClearEffect(
                    kind = InventoryMediaPreviewKind.SOUND,
                    assetId = soundId,
                    triggerNonce = triggerNonce,
                    durationMs = 2_000L,
                    onExpire = {
                        if (notice == PreviewPlaybackNotice.WORLD_SOUND) {
                            notice = PreviewPlaybackNotice.NONE
                        }
                    },
                )
                InventoryMediaPreviewSheetContent(
                    title = "Bell",
                    subtitle = "Sound · 0:02",
                    kind = InventoryMediaPreviewKind.SOUND,
                    soundLoadState = SoundAssetLoadState.Ready(2_000L),
                    playbackNotice = notice,
                    canPlayLocally = true,
                    canPlayInWorld = true,
                    canStop = false,
                    onPlayLocally = {},
                    onPlayInWorld = {
                        notice = PreviewPlaybackNotice.WORLD_SOUND
                        triggerNonce++
                    },
                    onStop = {},
                    onRetryLoad = {},
                    onAddToAo = null,
                    onMoreActions = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_preview_status_pill").assertDoesNotExist()
        composeRule.mainClock.autoAdvance = false

        // First tap on Play in World shows WORLD_SOUND notice while Stop stays disabled.
        val _ = composeRule.onNodeWithTag("inventory_preview_play_world").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_preview_status_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_preview_stop").assertIsNotEnabled()

        // Advance 1200ms (< 2000ms) and tap again: timer must reset for a full 2000ms.
        composeRule.mainClock.advanceTimeBy(1_200L)
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_preview_status_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_preview_play_world").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        // Advance 1200ms after second tap (2400ms+ since first tap, ~1200ms since second): still visible.
        composeRule.mainClock.advanceTimeBy(1_200L)
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_preview_status_pill").assertIsDisplayed()

        // Advance remaining 900ms (> 2000ms since second tap): notice auto-clears.
        composeRule.mainClock.advanceTimeBy(900L)
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_preview_status_pill").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun animationPreviewSheetScrollsToAoAndMoreActionsAt360dpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val animItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Victory Dance Celebration Loop",
            description = "",
            assetId = UUID.randomUUID(),
            assetType = InventoryActionLogic.ASSET_ANIMATION,
            invType = 19,
            flags = 0,
            ownerMask = 0x7FFF_FFFFL,
        )
        var aoAdded = false
        var moreOpened = false

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                MaterialTheme {
                    InventoryMediaPreviewSheet(
                        item = animItem,
                        inv = InventoryState(),
                        host = app.host,
                        onDismiss = {},
                        onOpenMoreActions = { moreOpened = true },
                        onAddAnimationToAo = { aoAdded = true },
                        selfAvatarIdOverride = UUID.randomUUID(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_media_preview_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_preview_add_to_ao")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(aoAdded)

        val _ = composeRule.onNodeWithTag("inventory_preview_more_actions")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(moreOpened)
    }

    @Test
    fun wrappedPreviewErrorAndStatusBadgesUseBoundedTileShapeAtLargeFontScalesInM3Expressive() {
        var fontScale by mutableFloatStateOf(1.5f)
        var soundLoadState by mutableStateOf<SoundAssetLoadState>(SoundAssetLoadState.Loading)
        var playbackNotice by mutableStateOf(PreviewPlaybackNotice.NONE)
        var expectedTileShape: Shape? = null
        var pillBadgeShape: Shape? = null
        var densityPx = 1f

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            densityPx = baseDensity.density
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    expectedTileShape = LocalLinkpointLook.current.tileShape
                    pillBadgeShape = LocalLinkpointLook.current.badgeShape
                    Box(modifier = Modifier.width(320.dp)) {
                        InventoryMediaPreviewSheetContent(
                            title = "Rainforest Canopy Loop",
                            subtitle = "Sound · Copy",
                            kind = InventoryMediaPreviewKind.SOUND,
                            soundLoadState = soundLoadState,
                            playbackNotice = playbackNotice,
                            canPlayLocally = soundLoadState is SoundAssetLoadState.Ready,
                            canPlayInWorld = true,
                            canStop = false,
                            onPlayLocally = {},
                            onPlayInWorld = {},
                            onStop = {},
                            onRetryLoad = {},
                            onAddToAo = null,
                            onMoreActions = {},
                        )
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeByFrame()

        // Single-line loading pill must remain on look.badgeShape.
        val loadingNode = composeRule
            .onNodeWithTag("inventory_preview_loading", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val loadingShapes = collectNodeShapes(loadingNode.layoutInfo)
        val initialBadgeShape = requireNotNull(pillBadgeShape)
        assertTrue(
            "inventory_preview_loading must retain look.badgeShape ($initialBadgeShape), found $loadingShapes",
            loadingShapes.contains(initialBadgeShape),
        )

        val radius = LayoutPacks.M3_EXPRESSIVE.cornerMedium.value

        fun assertBadgeUsesTileShapeAndClearsCorners(tag: String, scale: Float) {
            val tileShape = requireNotNull(expectedTileShape) as RoundedCornerShape
            val badgeShape = requireNotNull(pillBadgeShape)
            assertNotEquals(badgeShape, tileShape)

            val node = composeRule
                .onNodeWithTag(tag, useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val appliedShapes = collectNodeShapes(node.layoutInfo)
            assertTrue(
                "$tag (m3_expressive @ ${scale}x) must apply look.tileShape ($tileShape), found $appliedShapes",
                appliedShapes.contains(tileShape),
            )
            assertFalse(
                "$tag (m3_expressive @ ${scale}x) must not apply pill badgeShape ($badgeShape), found $appliedShapes",
                appliedShapes.contains(badgeShape),
            )

            val textNodes = collectTextDescendantNodes(node)
            assertTrue("$tag @ ${scale}x must contain text", textNodes.isNotEmpty())
            val badgeBounds = node.boundsInRoot
            val badgeLeftDp = badgeBounds.left / densityPx
            val badgeRightDp = badgeBounds.right / densityPx
            val badgeTopDp = badgeBounds.top / densityPx
            val badgeBottomDp = badgeBounds.bottom / densityPx

            for (textNode in textNodes) {
                val childBounds = textNode.boundsInRoot
                val childLeftDp = childBounds.left / densityPx
                val childRightDp = childBounds.right / densityPx
                val childTopDp = childBounds.top / densityPx
                val childBottomDp = childBounds.bottom / densityPx

                assertTrue(
                    "$tag text must stay within horizontal bounds @ ${scale}x",
                    childLeftDp >= badgeLeftDp && childRightDp <= badgeRightDp,
                )
                assertTrue(
                    "$tag text must stay within vertical bounds @ ${scale}x",
                    childTopDp >= badgeTopDp && childBottomDp <= badgeBottomDp,
                )
                val topVerticalInset = (childTopDp - badgeTopDp).coerceAtLeast(0f)
                val bottomVerticalInset = (badgeBottomDp - childBottomDp).coerceAtLeast(0f)
                val minVerticalInset = minOf(topVerticalInset, bottomVerticalInset)
                val requiredHorizontalInset = if (minVerticalInset < radius) {
                    (radius - sqrt((minVerticalInset * (2f * radius - minVerticalInset)).toDouble())).toFloat()
                } else {
                    0f
                }
                val leftInset = childLeftDp - badgeLeftDp
                val rightInset = badgeRightDp - childRightDp
                assertTrue(
                    "$tag text left inset (${leftInset}dp) must clear ${radius}dp corner (${requiredHorizontalInset}dp) @ ${scale}x",
                    leftInset >= requiredHorizontalInset,
                )
                assertTrue(
                    "$tag text right inset (${rightInset}dp) must clear ${radius}dp corner (${requiredHorizontalInset}dp) @ ${scale}x",
                    rightInset >= requiredHorizontalInset,
                )
            }
        }

        composeRule.mainClock.autoAdvance = true
        for (scale in listOf(1.5f, 2.0f)) {
            composeRule.runOnUiThread {
                fontScale = scale
                soundLoadState = SoundAssetLoadState.Failed("HTTP 503")
                playbackNotice = PreviewPlaybackNotice.NONE
            }
            composeRule.waitForIdle()
            assertBadgeUsesTileShapeAndClearsCorners("inventory_preview_error", scale)

            composeRule.runOnUiThread {
                soundLoadState = SoundAssetLoadState.Ready(6_000L)
                playbackNotice = PreviewPlaybackNotice.VOICE_OR_CALL_ACTIVE
            }
            composeRule.waitForIdle()
            assertBadgeUsesTileShapeAndClearsCorners("inventory_preview_status_pill", scale)
        }
    }

    @Test
    fun animationPreviewSheetRendersDecodedMetadataSubtitleAndTransportControls() {
        val sampleAnim = KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = 4,
            duration = 12.4f,
            emoteName = "",
            loopInPoint = 0.5f,
            loopOutPoint = 11.8f,
            loop = true,
            easeInDuration = 0.3f,
            easeOutDuration = 0.4f,
            handPose = 0,
            joints = listOf(
                KeyframeAnim.JointTrack("mTorso", 4, emptyList(), emptyList()),
                KeyframeAnim.JointTrack("mHead", 4, emptyList(), emptyList()),
            ),
        )
        var playPauseToggles = 0
        var loopToggles = 0
        var selectedSpeed = 1.0f

        composeRule.setContent {
            MaterialTheme {
                InventoryMediaPreviewSheetContent(
                    title = "Dance_Salsa_Loop_04",
                    subtitle = buildPreviewMetadataSubtitle(
                        typeLabel = "Animation",
                        permissionSummary = "Copy / Mod",
                        durationMs = null,
                        formattedDuration = formatAnimationSeconds(sampleAnim.safeDuration()),
                    ),
                    kind = InventoryMediaPreviewKind.ANIMATION,
                    soundLoadState = SoundAssetLoadState.Ready(0L),
                    animLoadState = AnimAssetLoadState.Ready(sampleAnim),
                    animTransport = LocalAnimTransportUiState(
                        active = true,
                        paused = false,
                        elapsedSec = 4.2f,
                        durationSec = sampleAnim.safeDuration(),
                        loopEnabled = true,
                        playbackRate = 1.0f,
                        controlsEnabled = true,
                    ),
                    playbackNotice = PreviewPlaybackNotice.LOCAL_ANIMATION,
                    canPlayLocally = true,
                    canPlayInWorld = true,
                    canStop = true,
                    onPlayLocally = {},
                    onPlayInWorld = {},
                    onStop = {},
                    onRetryLoad = {},
                    onTogglePlayPause = { playPauseToggles++ },
                    onToggleLoopOverride = { loopToggles++ },
                    onSelectPlaybackRate = { selectedSpeed = it },
                    onAddToAo = {},
                    onMoreActions = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("inventory_preview_subtitle").assertTextContains("12.4s", substring = true)
        val _ = composeRule.onNodeWithTag("inventory_preview_anim_metadata").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_preview_anim_priority").assertTextContains("4")
        val _ = composeRule.onNodeWithTag("inventory_preview_anim_duration").assertTextContains("12.4s")
        val _ = composeRule.onNodeWithTag("inventory_preview_anim_loop").assertTextContains("Yes (0.5s–11.8s)")
        val _ = composeRule.onNodeWithTag("inventory_preview_anim_ease_in").assertTextContains("0.3s")
        val _ = composeRule.onNodeWithTag("inventory_preview_anim_ease_out").assertTextContains("0.4s")
        val _ = composeRule.onNodeWithTag("inventory_preview_anim_joints").assertTextContains("2")

        val _ = composeRule.onNodeWithTag("inventory_preview_anim_elapsed").assertTextContains("4.2s")
        val _ = composeRule.onNodeWithTag("inventory_preview_anim_total").assertTextContains("12.4s")
        val _ = composeRule.onNodeWithTag("inventory_preview_anim_scrubber_container").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("inventory_preview_anim_scrubber").assertIsEnabled()

        val playPauseBtn = composeRule.onNodeWithTag("inventory_preview_anim_play_pause")
        val _ = playPauseBtn.assertIsEnabled().assertHeightIsAtLeast(48.dp).performClick()

        val loopChip = composeRule.onNodeWithTag("inventory_preview_anim_loop_toggle")
        val _ = loopChip.assertIsEnabled().assertHeightIsAtLeast(48.dp).performClick()

        for (rate in ANIM_PREVIEW_SPEED_STEPS) {
            val chip = composeRule.onNodeWithTag(animationSpeedTestTag(rate))
            val _ = chip.assertIsEnabled().assertHeightIsAtLeast(48.dp)
        }
        val _ = composeRule.onNodeWithTag(animationSpeedTestTag(0.5f)).performClick()

        assertEquals(1, playPauseToggles)
        assertEquals(1, loopToggles)
        assertEquals(0.5f, selectedSpeed, 1e-4f)
    }

    @Test
    fun animationPreviewSheetDisplaysLoadingErrorAndWorkingRetry() {
        var retries = 0
        var animLoadState by mutableStateOf<AnimAssetLoadState>(AnimAssetLoadState.Loading)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MaterialTheme {
                InventoryMediaPreviewSheetContent(
                    title = "Spin Move",
                    subtitle = "Animation · Copy",
                    kind = InventoryMediaPreviewKind.ANIMATION,
                    soundLoadState = SoundAssetLoadState.Ready(0L),
                    animLoadState = animLoadState,
                    playbackNotice = PreviewPlaybackNotice.NONE,
                    canPlayLocally = true,
                    canPlayInWorld = true,
                    canStop = false,
                    onPlayLocally = {},
                    onPlayInWorld = {},
                    onStop = {},
                    onRetryLoad = { retries++ },
                    onAddToAo = {},
                    onMoreActions = {},
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()

        val _ = composeRule.onNodeWithTag("inventory_preview_loading").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_preview_anim_metadata").assertDoesNotExist()

        composeRule.runOnUiThread {
            animLoadState = AnimAssetLoadState.Failed("HTTP 503")
        }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_preview_error").assertIsDisplayed()
        val retryBtn = composeRule.onNodeWithTag("inventory_preview_retry")
        val _ = retryBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun animationPreviewSheetDisablesLocalTransportWhenInWorldPlaybackActive() {
        composeRule.setContent {
            MaterialTheme {
                InventoryMediaPreviewSheetContent(
                    title = "Wave Hello",
                    subtitle = "Animation · 3.0s",
                    kind = InventoryMediaPreviewKind.ANIMATION,
                    soundLoadState = SoundAssetLoadState.Ready(0L),
                    animTransport = LocalAnimTransportUiState(
                        active = false,
                        paused = false,
                        elapsedSec = 0f,
                        durationSec = 3.0f,
                        loopEnabled = false,
                        playbackRate = 1.0f,
                        controlsEnabled = false,
                    ),
                    playbackNotice = PreviewPlaybackNotice.WORLD_ANIMATION,
                    canPlayLocally = true,
                    canPlayInWorld = true,
                    canStop = true,
                    onPlayLocally = {},
                    onPlayInWorld = {},
                    onStop = {},
                    onRetryLoad = {},
                    onAddToAo = {},
                    onMoreActions = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("inventory_preview_anim_scrubber").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("inventory_preview_anim_play_pause").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("inventory_preview_anim_loop_toggle").assertIsNotEnabled()
        for (rate in ANIM_PREVIEW_SPEED_STEPS) {
            val _ = composeRule.onNodeWithTag(animationSpeedTestTag(rate)).assertIsNotEnabled()
        }
    }

    @Test
    fun animationPreviewSheetUpdatesSceneStoreTransportAndResetsOnStop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfAvatarId = UUID.randomUUID()
        val bundledAnimId = BundledAnims.MANIFEST.keys.first()
        val animItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Bundled Preview Anim",
            description = "",
            assetId = bundledAnimId,
            assetType = InventoryActionLogic.ASSET_ANIMATION,
            invType = 19,
            flags = 0,
            ownerMask = 0x7FFF_FFFFL,
        )

        composeRule.setContent {
            MaterialTheme {
                InventoryMediaPreviewSheet(
                    item = animItem,
                    inv = InventoryState(),
                    host = app.host,
                    onDismiss = {},
                    onOpenMoreActions = {},
                    onAddAnimationToAo = {},
                    selfAvatarIdOverride = selfAvatarId,
                )
            }
        }

        composeRule.waitForIdle()
        // Bundled animation decodes immediately -> metadata card is rendered.
        val _ = composeRule.onNodeWithTag("inventory_preview_anim_metadata").assertIsDisplayed()
        // Before Play Locally, transport controls are disabled.
        val _ = composeRule.onNodeWithTag("inventory_preview_anim_play_pause").assertIsNotEnabled()

        // Tap Play Locally -> transport controls enable and SceneStore tracks local preview.
        val _ = composeRule.onNodeWithTag("inventory_preview_play_local").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_preview_anim_play_pause").assertIsEnabled()

        // Pause, toggle loop, and step speed to 0.5x.
        val _ = composeRule.onNodeWithTag("inventory_preview_anim_play_pause").performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("inventory_preview_anim_loop_toggle").performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag(animationSpeedTestTag(0.5f)).performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val state = app.host.session.scene.localPreviewAnimationState(selfAvatarId)
        assertNotNull(state)
        assertTrue(state!!.paused)
        assertEquals(0.5f, state.playbackRate, 1e-4f)
        assertNotNull(state.loopOverride)

        // Tap Stop -> clears local preview and resets transport state.
        val _ = composeRule.onNodeWithTag("inventory_preview_stop").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertNull(app.host.session.scene.localPreviewAnimationState(selfAvatarId))
        val _ = composeRule.onNodeWithTag("inventory_preview_anim_play_pause").assertIsNotEnabled()
    }

    private fun collectTextDescendantNodes(node: SemanticsNode): List<SemanticsNode> = buildList {
        fun visit(current: SemanticsNode) {
            if (SemanticsProperties.Text in current.config) {
                add(current)
            }
            current.children.forEach(::visit)
        }
        node.children.forEach(::visit)
    }

    private fun collectNodeShapes(layoutInfo: LayoutInfo): List<Shape> = buildList {
        layoutInfo.getModifierInfo().forEach { info ->
            val mod = info.modifier
            var clazz: Class<*>? = mod.javaClass
            while (clazz != null && clazz != Any::class.java) {
                clazz.declaredFields
                    .filter { field -> field.name == "shape" && Shape::class.java.isAssignableFrom(field.type) }
                    .forEach { field ->
                        field.isAccessible = true
                        (field.get(mod) as? Shape)?.let(::add)
                    }
                clazz = clazz.superclass
            }
        }
    }
}
