package app.linkpoint.wear

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.SoundEffectConstants
import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCameraCaptureState
import app.linkpoint.core.wear.WearCameraStatusSnapshot
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearImPreview
import app.linkpoint.core.wear.WearImUnreadSnapshot
import app.linkpoint.core.wear.WearOfferKind
import app.linkpoint.core.wear.WearOffersSnapshot
import app.linkpoint.core.wear.WearPendingOfferItem
import app.linkpoint.core.wear.WearPresenceKeys
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.wear.data.WearCommandResult
import app.linkpoint.wear.data.WearPresenceDataMapCodec
import app.linkpoint.wear.data.WearPresenceStore
import app.linkpoint.wear.ui.LocalWearFeedback
import app.linkpoint.wear.ui.LocalWearUiAudioFeedback
import app.linkpoint.wear.ui.ProvideWearAudioFeedback
import app.linkpoint.wear.ui.WearAudioButton
import app.linkpoint.wear.ui.WearAudioCompactButton
import app.linkpoint.wear.ui.WearAudioPolicyGate
import app.linkpoint.wear.ui.WearAudioTitleCard
import app.linkpoint.wear.ui.WearCameraScreen
import app.linkpoint.wear.ui.WearCompanionScreen
import app.linkpoint.wear.ui.WearCompanionTestTags
import app.linkpoint.wear.ui.WearFeedbackCue
import app.linkpoint.wear.ui.WearOsAudioPolicyState
import app.linkpoint.wear.ui.WearUiAudioCue
import app.linkpoint.wear.ui.rememberWearFeedback
import app.linkpoint.wear.ui.rememberWearUiAudioFeedback
import app.linkpoint.wear.ui.resolveWearHapticConstant
import com.google.android.gms.wearable.DataMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
class WearUiAudioComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun wearAudioPrimitivesEmitClickAudioOnceWhenEnabledAndNeverWhenDisabled() {
        var audioCount = 0
        var buttonClicks = 0
        var compactClicks = 0
        var cardClicks = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalWearUiAudioFeedback provides { audioCount++ }) {
                Column {
                    WearAudioButton(
                        onClick = { buttonClicks++ },
                        label = { Text("Primary") },
                        modifier = Modifier.testTag("wear_audio_btn"),
                    )
                    WearAudioButton(
                        onClick = { buttonClicks++ },
                        enabled = false,
                        label = { Text("Disabled") },
                        modifier = Modifier.testTag("wear_audio_btn_disabled"),
                    )
                    WearAudioCompactButton(
                        onClick = { compactClicks++ },
                        label = { Text("Compact") },
                        modifier = Modifier.testTag("wear_audio_compact"),
                    )
                    WearAudioTitleCard(
                        onClick = { cardClicks++ },
                        title = { Text("Card") },
                        modifier = Modifier.testTag("wear_audio_card"),
                    )
                }
            }
        }

        composeRule.onNodeWithTag("wear_audio_btn").assertIsEnabled().performClick()
        composeRule.onNodeWithTag("wear_audio_btn_disabled").assertIsNotEnabled()
        composeRule.onNodeWithTag("wear_audio_compact").assertIsEnabled().performClick()
        composeRule.onNodeWithTag("wear_audio_card").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals(1, buttonClicks)
        assertEquals(1, compactClicks)
        assertEquals(1, cardClicks)
        assertEquals(3, audioCount)
    }

    @Test
    fun wearAudioPrimitivesSuppressClickAudioWhenAudioCueIsNull() {
        val cues = mutableListOf<WearUiAudioCue>()
        var buttonClicks = 0
        var compactClicks = 0
        var cardClicks = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalWearUiAudioFeedback provides { cue -> cues += cue }) {
                Column {
                    WearAudioButton(
                        onClick = { buttonClicks++ },
                        audioCue = null,
                        label = { Text("Silent Primary") },
                        modifier = Modifier.testTag("wear_silent_btn"),
                    )
                    WearAudioCompactButton(
                        onClick = { compactClicks++ },
                        audioCue = null,
                        label = { Text("Silent Compact") },
                        modifier = Modifier.testTag("wear_silent_compact"),
                    )
                    WearAudioTitleCard(
                        onClick = { cardClicks++ },
                        audioCue = null,
                        title = { Text("Silent Card") },
                        modifier = Modifier.testTag("wear_silent_card"),
                    )
                }
            }
        }

        composeRule.onNodeWithTag("wear_silent_btn").assertIsEnabled().performClick()
        composeRule.onNodeWithTag("wear_silent_compact").assertIsEnabled().performClick()
        composeRule.onNodeWithTag("wear_silent_card").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals(1, buttonClicks)
        assertEquals(1, compactClicks)
        assertEquals(1, cardClicks)
        assertEquals(emptyList<WearUiAudioCue>(), cues)
    }

    @Test
    fun allOverviewNavigationButtonsAndBackChipsEmitOnlyNavigationCue() {
        val cues = mutableListOf<WearUiAudioCue>()
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 2,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWearUiAudioFeedback provides { cue -> cues += cue }) {
                WearCompanionScreen(
                    snapshot = snapshot,
                    onCommand = { WearCommandResult.Sent },
                )
            }
        }
        composeRule.waitForIdle()
        assertEquals(emptyList<WearUiAudioCue>(), cues)

        val navChips = listOf(
            WearCompanionTestTags.NAV_IM_CHIP,
            WearCompanionTestTags.NAV_RADAR_CHIP,
            WearCompanionTestTags.NAV_ROUTINES_CHIP,
            WearCompanionTestTags.NAV_OFFERS_CHIP,
            WearCompanionTestTags.NAV_OUTFITS_CHIP,
            WearCompanionTestTags.NAV_CAMERA_CHIP,
        )

        navChips.forEach { navTag ->
            cues.clear()
            composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(navTag))
            composeRule.onNodeWithTag(navTag).performClick()
            composeRule.waitForIdle()
            assertEquals("Expected only NAVIGATION for $navTag", listOf(WearUiAudioCue.NAVIGATION), cues)

            cues.clear()
            composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(WearCompanionTestTags.BACK_CHIP))
            composeRule.onNodeWithTag(WearCompanionTestTags.BACK_CHIP).performClick()
            composeRule.waitForIdle()
            assertEquals("Expected only NAVIGATION on BACK from $navTag", listOf(WearUiAudioCue.NAVIGATION), cues)
        }
    }

    @Test
    fun wearOverviewScreenControlsEmitClickAudioOnTap() {
        var audioCount = 0
        val commands = mutableListOf<WearCommand>()
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 3,
            unreadImCount = 1,
            voiceActive = true,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWearUiAudioFeedback provides { audioCount++ }) {
                WearCompanionScreen(
                    snapshot = snapshot,
                    onCommand = { cmd ->
                        commands += cmd
                        WearCommandResult.Sent
                    },
                )
            }
        }

        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).performClick()
        composeRule.waitForIdle()
        assertEquals(1, audioCount)
        assertEquals(listOf<WearCommand>(WearCommand.RequestSync), commands)

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.VOICE_MUTE_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.VOICE_MUTE_CHIP).performClick()
        composeRule.waitForIdle()
        assertEquals(2, audioCount)
        assertEquals(
            listOf<WearCommand>(WearCommand.RequestSync, WearCommand.ToggleVoiceMute),
            commands,
        )
    }

    @Test
    fun wearAudioPrimitivesAcceptSurfaceTransformationInsideTransformingLazyColumn() {
        var audioCount = 0
        var buttonClicks = 0
        var compactClicks = 0
        var cardClicks = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalWearUiAudioFeedback provides { audioCount++ }) {
                val transformationSpec = rememberTransformationSpec()
                TransformingLazyColumn {
                    item {
                        WearAudioButton(
                            onClick = { buttonClicks++ },
                            transformation = SurfaceTransformation(transformationSpec),
                            label = { Text("Transforming Primary") },
                            modifier = Modifier
                                .transformedHeight(this, transformationSpec)
                                .testTag("wear_transform_btn"),
                        )
                    }
                    item {
                        WearAudioCompactButton(
                            onClick = { compactClicks++ },
                            transformation = SurfaceTransformation(transformationSpec),
                            label = { Text("Transforming Compact") },
                            modifier = Modifier
                                .transformedHeight(this, transformationSpec)
                                .testTag("wear_transform_compact"),
                        )
                    }
                    item {
                        WearAudioTitleCard(
                            onClick = { cardClicks++ },
                            transformation = SurfaceTransformation(transformationSpec),
                            title = { Text("Transforming Card") },
                            modifier = Modifier
                                .transformedHeight(this, transformationSpec)
                                .testTag("wear_transform_card"),
                        )
                    }
                }
            }
        }

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag("wear_transform_btn"))
        composeRule.onNodeWithTag("wear_transform_btn").assertIsEnabled().performClick()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag("wear_transform_compact"))
        composeRule.onNodeWithTag("wear_transform_compact").assertIsEnabled().performClick()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag("wear_transform_card"))
        composeRule.onNodeWithTag("wear_transform_card").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals(1, buttonClicks)
        assertEquals(1, compactClicks)
        assertEquals(1, cardClicks)
        assertEquals(3, audioCount)
    }

    @Test
    fun policyGateSuppressesAudioUnderAllPolicyConditionsAndControlsHapticFallback() {
        var osState = WearOsAudioPolicyState(
            audioMode = AudioManager.MODE_NORMAL,
            ringerMode = AudioManager.RINGER_MODE_NORMAL,
            interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL,
            soundEffectsEnabled = true,
        )
        val directExecutor = Executor { it.run() }
        val deferredTasks = mutableListOf<Runnable>()

        // Cold gate fails closed until async refresh populates OS state.
        val coldGate = WearAudioPolicyGate(
            queryOsState = { osState },
            observerHandle = WearAudioPolicyGate.NoOpObserverHandle,
            refreshExecutor = Executor { deferredTasks += it },
        )
        val normalSnapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            voiceActive = false,
            uiSoundsEnabled = true,
            hapticFeedbackEnabled = true,
        )
        val coldDecision = coldGate.evaluateFeedback(normalSnapshot, localUiAudioMuted = false)
        assertFalse(coldDecision.allowAudio)
        assertTrue(coldDecision.allowHapticFallback)
        assertTrue(coldDecision.allowHaptics)

        // Running the queued refresh warms the cache and allows audio.
        deferredTasks.forEach { it.run() }
        val warmDecision = coldGate.evaluateFeedback(normalSnapshot, localUiAudioMuted = false)
        assertTrue(warmDecision.allowAudio)
        assertFalse(warmDecision.allowHapticFallback)
        assertTrue(warmDecision.allowHaptics)

        val gate = WearAudioPolicyGate(
            queryOsState = { osState },
            observerHandle = WearAudioPolicyGate.NoOpObserverHandle,
            refreshExecutor = directExecutor,
        )
        gate.startObserving()

        // Watch-local mute suppresses audio and enables haptic fallback.
        val localMuted = gate.evaluateFeedback(normalSnapshot, localUiAudioMuted = true)
        assertFalse(localMuted.allowAudio)
        assertTrue(localMuted.allowHapticFallback)
        assertTrue(localMuted.allowHaptics)

        // Phone UI sounds disabled suppresses audio; disabling haptics also disables haptic fallback.
        val phoneMutedWithHaptics = gate.evaluateFeedback(
            normalSnapshot.copy(uiSoundsEnabled = false, hapticFeedbackEnabled = true),
            localUiAudioMuted = false,
        )
        assertFalse(phoneMutedWithHaptics.allowAudio)
        assertTrue(phoneMutedWithHaptics.allowHapticFallback)
        assertTrue(phoneMutedWithHaptics.allowHaptics)

        val phoneMutedNoHaptics = gate.evaluateFeedback(
            normalSnapshot.copy(uiSoundsEnabled = false, hapticFeedbackEnabled = false),
            localUiAudioMuted = false,
        )
        assertFalse(phoneMutedNoHaptics.allowAudio)
        assertFalse(phoneMutedNoHaptics.allowHapticFallback)
        assertFalse(phoneMutedNoHaptics.allowHaptics)

        val audioAllowedNoHaptics = gate.evaluateFeedback(
            normalSnapshot.copy(uiSoundsEnabled = true, hapticFeedbackEnabled = false),
            localUiAudioMuted = false,
        )
        assertTrue(audioAllowedNoHaptics.allowAudio)
        assertFalse(audioAllowedNoHaptics.allowHapticFallback)
        assertFalse(audioAllowedNoHaptics.allowHaptics)

        // Active Second Life voice suppresses UI audio.
        val voiceActiveDecision = gate.evaluateFeedback(
            normalSnapshot.copy(voiceActive = true),
            localUiAudioMuted = false,
        )
        assertFalse(voiceActiveDecision.allowAudio)
        assertTrue(voiceActiveDecision.allowHapticFallback)

        // OS ringer silent / vibrate suppresses audio.
        for (ringer in listOf(AudioManager.RINGER_MODE_SILENT, AudioManager.RINGER_MODE_VIBRATE)) {
            osState = osState.copy(ringerMode = ringer)
            gate.refreshAsync()
            assertFalse(gate.evaluateFeedback(normalSnapshot, localUiAudioMuted = false).allowAudio)
        }
        osState = osState.copy(ringerMode = AudioManager.RINGER_MODE_NORMAL)

        // OS call / communication / ringtone modes suppress audio.
        for (mode in listOf(
            AudioManager.MODE_IN_CALL,
            AudioManager.MODE_IN_COMMUNICATION,
            AudioManager.MODE_RINGTONE,
        )) {
            osState = osState.copy(audioMode = mode)
            gate.refreshAsync()
            assertFalse(gate.evaluateFeedback(normalSnapshot, localUiAudioMuted = false).allowAudio)
        }
        osState = osState.copy(audioMode = AudioManager.MODE_NORMAL)

        // DND interruption filters suppress audio.
        for (filter in listOf(
            NotificationManager.INTERRUPTION_FILTER_PRIORITY,
            NotificationManager.INTERRUPTION_FILTER_NONE,
            NotificationManager.INTERRUPTION_FILTER_ALARMS,
        )) {
            osState = osState.copy(interruptionFilter = filter)
            gate.refreshAsync()
            assertFalse(gate.evaluateFeedback(normalSnapshot, localUiAudioMuted = false).allowAudio)
        }
        osState = osState.copy(interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL)

        // System touch sound effects disabled suppresses audio.
        osState = osState.copy(soundEffectsEnabled = false)
        gate.refreshAsync()
        assertFalse(gate.evaluateFeedback(normalSnapshot, localUiAudioMuted = false).allowAudio)

        // Restoring all conditions re-enables audio.
        osState = osState.copy(soundEffectsEnabled = true)
        gate.refreshAsync()
        val restored = gate.evaluateFeedback(normalSnapshot, localUiAudioMuted = false)
        assertTrue(restored.allowAudio)
        assertFalse(restored.allowHapticFallback)
        gate.stopObserving()
    }

    @Test
    fun wearPresenceStorePersistsAudioPreferencesAndLocalMuteOverrideAcrossColdReload() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        WearPresenceStore.resetForTesting()
        try {
            val map = DataMap().apply {
                putBoolean(WearPresenceKeys.CONNECTED, true)
                putString(WearPresenceKeys.REGION_NAME, "Morris")
                putInt(WearPresenceKeys.ONLINE_FRIENDS_COUNT, 2)
                putBoolean(WearPresenceKeys.KEY_UI_SOUNDS_ENABLED, false)
                putBoolean(WearPresenceKeys.KEY_HAPTIC_FEEDBACK_ENABLED, false)
            }
            val decoded = WearPresenceDataMapCodec.fromDataMap(map)
            WearPresenceStore.update(context, decoded)
            assertFalse(decoded.uiSoundsEnabled)
            assertFalse(decoded.hapticFeedbackEnabled)

            WearPresenceStore.setLocalUiAudioMuted(context, true)
            assertTrue(WearPresenceStore.localUiAudioMuted.value)

            // Reset in-memory caches and verify cold reload reads persisted preferences.
            WearPresenceStore.resetForTesting()
            val reloadedSnapshot = WearPresenceStore.read(context)
            assertFalse(reloadedSnapshot.uiSoundsEnabled)
            assertFalse(reloadedSnapshot.hapticFeedbackEnabled)
            assertTrue(WearPresenceStore.localUiAudioMuted.value)
        } finally {
            WearPresenceStore.setLocalUiAudioMuted(context, false)
            WearPresenceStore.resetForTesting()
        }
    }

    @Test
    fun wearOverviewScreenLocalMuteToggleWorksWhenOnlineAndOffline() {
        val cues = mutableListOf<WearUiAudioCue>()
        var localMuted by mutableStateOf(false)
        var snapshot by mutableStateOf(WearPresenceSnapshot.OFFLINE)

        composeRule.setContent {
            CompositionLocalProvider(LocalWearUiAudioFeedback provides { cue -> cues += cue }) {
                WearCompanionScreen(
                    snapshot = snapshot,
                    localUiAudioMuted = localMuted,
                    onToggleLocalUiAudioMuted = { localMuted = !localMuted },
                    onCommand = { WearCommandResult.Sent },
                )
            }
        }

        // Offline: watch-local mute toggle must remain enabled and toggle state.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.LOCAL_AUDIO_MUTE_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.LOCAL_AUDIO_MUTE_CHIP)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(localMuted)
        assertEquals(listOf(WearUiAudioCue.CLICK), cues)

        // Online: watch-local mute toggle also works.
        snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 1,
        )
        composeRule.waitForIdle()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.LOCAL_AUDIO_MUTE_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.LOCAL_AUDIO_MUTE_CHIP)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertFalse(localMuted)
        assertEquals(listOf(WearUiAudioCue.CLICK, WearUiAudioCue.CLICK), cues)
    }

    @Test
    fun wearAudioAlertDialogAndNavigationEmitSemanticCues() {
        val cues = mutableListOf<WearUiAudioCue>()
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 2,
        )
        val offersSnapshot = WearOffersSnapshot(
            connected = true,
            offers = listOf(
                WearPendingOfferItem(
                    id = "11111111-2222-3333-4444-555555555555",
                    kind = WearOfferKind.LURE,
                    fromName = "Alice",
                    messagePreview = "Join me!",
                ),
                WearPendingOfferItem(
                    id = "22222222-3333-4444-5555-666666666666",
                    kind = WearOfferKind.FRIEND,
                    fromName = "Bob",
                    messagePreview = "Add me as a friend",
                ),
            ),
            totalCount = 2,
        )
        val unreadIms = WearImUnreadSnapshot(
            connected = true,
            threads = listOf(
                WearImPreview(
                    peerId = "peer-1",
                    peerName = "Alice",
                    lastMessagePreview = "Hello there!",
                    unreadCount = 1,
                ),
            ),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWearUiAudioFeedback provides { cue -> cues += cue }) {
                WearCompanionScreen(
                    snapshot = snapshot,
                    unreadIms = unreadIms,
                    pendingOffers = offersSnapshot,
                    onCommand = { WearCommandResult.Sent },
                )
            }
        }

        // Initial composition on OVERVIEW should not emit a spurious NAVIGATION cue.
        composeRule.waitForIdle()
        assertTrue("Expected no cues on initial launch, got $cues", cues.isEmpty())

        // Open and cancel Teleport Home confirmation dialog -> only MODAL_OPEN and MODAL_DISMISS.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.TELEPORT_HOME_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_HOME_CHIP).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(WearUiAudioCue.MODAL_OPEN), cues)

        cues.clear()
        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_CONFIRM_CANCEL).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(WearUiAudioCue.MODAL_DISMISS), cues)

        // Open and confirm Teleport Home confirmation dialog -> only MODAL_OPEN and MODAL_DISMISS.
        cues.clear()
        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_HOME_CHIP).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(WearUiAudioCue.MODAL_OPEN), cues)

        cues.clear()
        composeRule.onNodeWithTag(WearCompanionTestTags.TELEPORT_CONFIRM_YES).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(WearUiAudioCue.MODAL_DISMISS), cues)

        // Navigate to Offers screen -> emits only NAVIGATION cue.
        cues.clear()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.NAV_OFFERS_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.NAV_OFFERS_CHIP).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(WearUiAudioCue.NAVIGATION), cues)

        // Open and cancel Offer confirmation dialog -> emits only MODAL_OPEN and MODAL_DISMISS.
        cues.clear()
        val acceptLureTag = "${WearCompanionTestTags.OFFER_ACCEPT_PREFIX}11111111-2222-3333-4444-555555555555"
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(acceptLureTag))
        composeRule.onNodeWithTag(acceptLureTag).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(WearUiAudioCue.MODAL_OPEN), cues)

        cues.clear()
        composeRule.onNodeWithTag(WearCompanionTestTags.OFFER_CONFIRM_CANCEL).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(WearUiAudioCue.MODAL_DISMISS), cues)

        // Open and confirm Offer confirmation dialog -> emits only MODAL_OPEN and MODAL_DISMISS.
        cues.clear()
        composeRule.onNodeWithTag(acceptLureTag).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(WearUiAudioCue.MODAL_OPEN), cues)

        cues.clear()
        composeRule.onNodeWithTag(WearCompanionTestTags.OFFER_CONFIRM_YES).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(WearUiAudioCue.MODAL_DISMISS), cues)

        // Accepting a non-confirmed offer still emits CLICK.
        cues.clear()
        val acceptFriendTag = "${WearCompanionTestTags.OFFER_ACCEPT_PREFIX}22222222-3333-4444-5555-666666666666"
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(acceptFriendTag))
        composeRule.onNodeWithTag(acceptFriendTag).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(WearUiAudioCue.CLICK), cues)

        // Navigating back from Offers emits only NAVIGATION.
        cues.clear()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(WearCompanionTestTags.BACK_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.BACK_CHIP).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(WearUiAudioCue.NAVIGATION), cues)

        // Navigating to IM list, into a thread card, and back out emits only NAVIGATION per hop.
        cues.clear()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.NAV_IM_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.NAV_IM_CHIP).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(WearUiAudioCue.NAVIGATION), cues)

        cues.clear()
        val threadTag = "${WearCompanionTestTags.IM_THREAD_PREFIX}peer-1"
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(threadTag))
        composeRule.onNodeWithTag(threadTag).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(WearUiAudioCue.NAVIGATION), cues)

        cues.clear()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(WearCompanionTestTags.BACK_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.BACK_CHIP).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(WearUiAudioCue.NAVIGATION), cues)

        cues.clear()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasTestTag(WearCompanionTestTags.BACK_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.BACK_CHIP).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(WearUiAudioCue.NAVIGATION), cues)
    }

    @Test
    fun localMuteToggleEvaluatesPostTogglePolicyUnderProvideWearAudioFeedback() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val recordingView = RecordingFeedbackView(context)
        val osState = WearOsAudioPolicyState(
            audioMode = AudioManager.MODE_NORMAL,
            ringerMode = AudioManager.RINGER_MODE_NORMAL,
            interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL,
            soundEffectsEnabled = true,
        )
        val gate = WearAudioPolicyGate(
            queryOsState = { osState },
            observerHandle = WearAudioPolicyGate.NoOpObserverHandle,
            refreshExecutor = Executor { it.run() },
        )
        gate.startObserving()

        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 2,
            voiceActive = false,
            uiSoundsEnabled = true,
            hapticFeedbackEnabled = true,
            presenceStatus = PresenceStatus.ONLINE,
        )
        var localMuted by mutableStateOf(false)

        composeRule.setContent {
            val realView = LocalView.current
            CompositionLocalProvider(LocalView provides recordingView) {
                ProvideWearAudioFeedback(
                    audioPolicyGate = gate,
                    snapshot = snapshot,
                    localUiAudioMuted = localMuted,
                ) {
                    CompositionLocalProvider(LocalView provides realView) {
                        WearCompanionScreen(
                            snapshot = snapshot,
                            localUiAudioMuted = localMuted,
                            onToggleLocalUiAudioMuted = { muted -> localMuted = muted },
                            onCommand = { WearCommandResult.Sent },
                        )
                    }
                }
            }
        }

        // Initial composition emits no sound or haptic cues.
        composeRule.waitForIdle()
        assertEquals(emptyList<Int>(), recordingView.soundEffects)
        assertEquals(emptyList<Int>(), recordingView.hapticFeedbacks)

        // External persistence hydration changing localUiAudioMuted emits no spurious cues.
        composeRule.runOnIdle { localMuted = true }
        composeRule.waitForIdle()
        assertEquals(emptyList<Int>(), recordingView.soundEffects)
        assertEquals(emptyList<Int>(), recordingView.hapticFeedbacks)

        composeRule.runOnIdle { localMuted = false }
        composeRule.waitForIdle()
        assertEquals(emptyList<Int>(), recordingView.soundEffects)
        assertEquals(emptyList<Int>(), recordingView.hapticFeedbacks)

        // Tapping LOCAL_AUDIO_MUTE_CHIP to mute emits zero sound effects and one CONTEXT_CLICK haptic fallback.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.LOCAL_AUDIO_MUTE_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.LOCAL_AUDIO_MUTE_CHIP).performClick()
        composeRule.waitForIdle()
        assertTrue(localMuted)
        assertEquals(emptyList<Int>(), recordingView.soundEffects)
        assertEquals(listOf(HapticFeedbackConstants.CONTEXT_CLICK), recordingView.hapticFeedbacks)

        // Tapping LOCAL_AUDIO_MUTE_CHIP to unmute emits SoundEffectConstants.CLICK and zero haptic fallback.
        recordingView.clear()
        composeRule.onNodeWithTag(WearCompanionTestTags.LOCAL_AUDIO_MUTE_CHIP).performClick()
        composeRule.waitForIdle()
        assertFalse(localMuted)
        assertEquals(listOf(SoundEffectConstants.CLICK), recordingView.soundEffects)
        assertEquals(emptyList<Int>(), recordingView.hapticFeedbacks)

        gate.stopObserving()
    }

    @Test
    fun wearCameraScreenEmitsCountdownTicksAndOutcomeCuesWithoutReplayingInitialStatus() {
        val emittedCues = mutableListOf<WearFeedbackCue>()
        var cameraStatus by mutableStateOf(
            WearCameraStatusSnapshot(
                state = WearCameraCaptureState.SAVED,
                fileName = "stale_snapshot.jpg",
                updatedAtMs = 1_000L,
            ),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWearFeedback provides { cue -> emittedCues += cue }) {
                WearCameraScreen(
                    isConnected = true,
                    cameraStatus = cameraStatus,
                    listState = rememberTransformingLazyColumnState(),
                    isSending = false,
                    feedbackBanner = null,
                    onCapture = {},
                    onBack = {},
                )
            }
        }

        // Opening the screen on an already-SAVED state must not replay a SUCCESS cue.
        composeRule.waitForIdle()
        assertEquals(emptyList<WearFeedbackCue>(), emittedCues)

        // Triggering the 3s timer emits three COUNTDOWN_TICK cues as the countdown completes.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.CAMERA_TIMER_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.CAMERA_TIMER_CHIP).performClick()
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(3_500L)
        composeRule.waitForIdle()
        assertEquals(
            listOf(
                WearFeedbackCue.COUNTDOWN_TICK,
                WearFeedbackCue.COUNTDOWN_TICK,
                WearFeedbackCue.COUNTDOWN_TICK,
            ),
            emittedCues,
        )

        // Transitioning to CAPTURING emits no cue; transitioning to SAVED emits SUCCESS; ERROR emits ERROR.
        composeRule.runOnIdle {
            cameraStatus = WearCameraStatusSnapshot(
                state = WearCameraCaptureState.CAPTURING,
                updatedAtMs = 2_000L,
            )
        }
        composeRule.waitForIdle()
        assertEquals(3, emittedCues.size)

        composeRule.runOnIdle {
            cameraStatus = WearCameraStatusSnapshot(
                state = WearCameraCaptureState.SAVED,
                fileName = "new_snapshot.jpg",
                updatedAtMs = 3_000L,
            )
        }
        composeRule.waitForIdle()
        assertEquals(WearFeedbackCue.SUCCESS, emittedCues.last())
        assertEquals(4, emittedCues.size)

        composeRule.runOnIdle {
            cameraStatus = WearCameraStatusSnapshot(
                state = WearCameraCaptureState.ERROR,
                errorMessage = "Viewport inactive",
                updatedAtMs = 4_000L,
            )
        }
        composeRule.waitForIdle()
        assertEquals(WearFeedbackCue.ERROR, emittedCues.last())
        assertEquals(5, emittedCues.size)
    }

    @Test
    fun wearCompanionScreenEmitsSuccessAndErrorCuesForCommandResults() {
        val emittedCues = mutableListOf<WearFeedbackCue>()
        val results = ArrayDeque<WearCommandResult>(
            listOf(
                WearCommandResult.Sent,
                WearCommandResult.NoConnectedPhone,
                WearCommandResult.Failed(),
            ),
        )
        val snapshot = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 2,
            unreadImCount = 0,
            voiceActive = true,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWearFeedback provides { cue -> emittedCues += cue }) {
                WearCompanionScreen(
                    snapshot = snapshot,
                    onCommand = { results.removeFirst() },
                )
            }
        }

        // 1. Sent -> SUCCESS
        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(WearFeedbackCue.SUCCESS), emittedCues)

        // 2. NoConnectedPhone -> ERROR
        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(WearFeedbackCue.SUCCESS, WearFeedbackCue.ERROR),
            emittedCues,
        )

        // 3. Failed -> ERROR
        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(WearFeedbackCue.SUCCESS, WearFeedbackCue.ERROR, WearFeedbackCue.ERROR),
            emittedCues,
        )
    }

    @Test
    fun resolveWearHapticConstantMapsCuesAcrossApiLevels() {
        assertEquals(
            HapticFeedbackConstants.CLOCK_TICK,
            resolveWearHapticConstant(WearFeedbackCue.COUNTDOWN_TICK, Build.VERSION_CODES.R),
        )
        assertEquals(
            HapticFeedbackConstants.CONFIRM,
            resolveWearHapticConstant(WearFeedbackCue.SUCCESS, Build.VERSION_CODES.R),
        )
        assertEquals(
            HapticFeedbackConstants.REJECT,
            resolveWearHapticConstant(WearFeedbackCue.ERROR, Build.VERSION_CODES.R),
        )

        assertEquals(
            HapticFeedbackConstants.CLOCK_TICK,
            resolveWearHapticConstant(WearFeedbackCue.COUNTDOWN_TICK, Build.VERSION_CODES.Q),
        )
        assertEquals(
            HapticFeedbackConstants.CONTEXT_CLICK,
            resolveWearHapticConstant(WearFeedbackCue.SUCCESS, Build.VERSION_CODES.Q),
        )
        assertEquals(
            HapticFeedbackConstants.LONG_PRESS,
            resolveWearHapticConstant(WearFeedbackCue.ERROR, Build.VERSION_CODES.Q),
        )
    }

    @Test
    fun provideWearAudioFeedbackEnforcesPolicyForWearCompanionScreenCommandResults() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val recordingView = RecordingFeedbackView(context)
        var osState = WearOsAudioPolicyState(
            audioMode = AudioManager.MODE_NORMAL,
            ringerMode = AudioManager.RINGER_MODE_NORMAL,
            interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL,
            soundEffectsEnabled = true,
        )
        val gate = WearAudioPolicyGate(
            queryOsState = { osState },
            observerHandle = WearAudioPolicyGate.NoOpObserverHandle,
            refreshExecutor = Executor { it.run() },
        )
        gate.startObserving()

        var snapshot by mutableStateOf(
            WearPresenceSnapshot(
                connected = true,
                regionName = "Ahern",
                onlineFriendsCount = 2,
                voiceActive = false,
                uiSoundsEnabled = true,
                hapticFeedbackEnabled = true,
                presenceStatus = PresenceStatus.ONLINE,
            ),
        )
        var localMuted by mutableStateOf(false)
        var nextResult: WearCommandResult = WearCommandResult.Sent

        composeRule.setContent {
            val realView = LocalView.current
            CompositionLocalProvider(LocalView provides recordingView) {
                ProvideWearAudioFeedback(
                    audioPolicyGate = gate,
                    snapshot = snapshot,
                    localUiAudioMuted = localMuted,
                ) {
                    CompositionLocalProvider(LocalView provides realView) {
                        WearCompanionScreen(
                            snapshot = snapshot,
                            localUiAudioMuted = localMuted,
                            onCommand = { nextResult },
                        )
                    }
                }
            }
        }

        val successHaptic = resolveWearHapticConstant(WearFeedbackCue.SUCCESS)
        val errorHaptic = resolveWearHapticConstant(WearFeedbackCue.ERROR)

        // 1. Policy allows both audio and haptics: Sent emits card CLICK + SUCCESS audio & haptic.
        nextResult = WearCommandResult.Sent
        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(SoundEffectConstants.CLICK, SoundEffectConstants.CLICK),
            recordingView.soundEffects,
        )
        assertEquals(listOf(successHaptic), recordingView.hapticFeedbacks)

        // 2. Local mute suppresses audio while preserving haptic fallback and semantic haptics.
        recordingView.clear()
        composeRule.runOnIdle { localMuted = true }
        composeRule.waitForIdle()
        nextResult = WearCommandResult.Failed()
        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<Int>(), recordingView.soundEffects)
        assertEquals(
            listOf(HapticFeedbackConstants.CONTEXT_CLICK, errorHaptic),
            recordingView.hapticFeedbacks,
        )

        // 3. uiSoundsEnabled = false suppresses audio while preserving haptics.
        recordingView.clear()
        composeRule.runOnIdle {
            localMuted = false
            snapshot = snapshot.copy(uiSoundsEnabled = false)
        }
        composeRule.waitForIdle()
        nextResult = WearCommandResult.Sent
        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<Int>(), recordingView.soundEffects)
        assertEquals(
            listOf(HapticFeedbackConstants.CONTEXT_CLICK, successHaptic),
            recordingView.hapticFeedbacks,
        )

        // 4. voiceActive = true suppresses audio while preserving haptics.
        recordingView.clear()
        composeRule.runOnIdle {
            snapshot = snapshot.copy(uiSoundsEnabled = true, voiceActive = true)
        }
        composeRule.waitForIdle()
        nextResult = WearCommandResult.NoConnectedPhone
        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<Int>(), recordingView.soundEffects)
        assertEquals(
            listOf(HapticFeedbackConstants.CONTEXT_CLICK, errorHaptic),
            recordingView.hapticFeedbacks,
        )

        // 5. DND suppresses audio while preserving haptics.
        recordingView.clear()
        composeRule.runOnIdle {
            snapshot = snapshot.copy(voiceActive = false)
        }
        osState = osState.copy(interruptionFilter = NotificationManager.INTERRUPTION_FILTER_NONE)
        gate.refreshAsync()
        composeRule.waitForIdle()
        nextResult = WearCommandResult.Sent
        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<Int>(), recordingView.soundEffects)
        assertEquals(
            listOf(HapticFeedbackConstants.CONTEXT_CLICK, successHaptic),
            recordingView.hapticFeedbacks,
        )

        // 6. Silent ringer suppresses audio while preserving haptics.
        recordingView.clear()
        osState = osState.copy(
            interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL,
            ringerMode = AudioManager.RINGER_MODE_SILENT,
        )
        gate.refreshAsync()
        nextResult = WearCommandResult.Sent
        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<Int>(), recordingView.soundEffects)
        assertEquals(
            listOf(HapticFeedbackConstants.CONTEXT_CLICK, successHaptic),
            recordingView.hapticFeedbacks,
        )

        // 7. Silent ringer + hapticFeedbackEnabled = false suppresses both audio and haptics.
        recordingView.clear()
        composeRule.runOnIdle {
            snapshot = snapshot.copy(hapticFeedbackEnabled = false)
        }
        composeRule.waitForIdle()
        nextResult = WearCommandResult.Failed()
        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<Int>(), recordingView.soundEffects)
        assertEquals(emptyList<Int>(), recordingView.hapticFeedbacks)

        // 8. Normal ringer + hapticFeedbackEnabled = false allows audio and emits zero haptics.
        recordingView.clear()
        osState = osState.copy(ringerMode = AudioManager.RINGER_MODE_NORMAL)
        gate.refreshAsync()
        nextResult = WearCommandResult.Sent
        composeRule.onNodeWithTag(WearCompanionTestTags.REGION_CARD).performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(SoundEffectConstants.CLICK, SoundEffectConstants.CLICK),
            recordingView.soundEffects,
        )
        assertEquals(emptyList<Int>(), recordingView.hapticFeedbacks)

        gate.stopObserving()
    }

    @Test
    fun provideWearAudioFeedbackEnforcesPolicyForWearCameraScreenCountdownAndOutcomes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val recordingView = RecordingFeedbackView(context)
        var osState = WearOsAudioPolicyState(
            audioMode = AudioManager.MODE_NORMAL,
            ringerMode = AudioManager.RINGER_MODE_NORMAL,
            interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL,
            soundEffectsEnabled = true,
        )
        val gate = WearAudioPolicyGate(
            queryOsState = { osState },
            observerHandle = WearAudioPolicyGate.NoOpObserverHandle,
            refreshExecutor = Executor { it.run() },
        )
        gate.startObserving()

        var snapshot by mutableStateOf(
            WearPresenceSnapshot(
                connected = true,
                regionName = "Ahern",
                voiceActive = false,
                uiSoundsEnabled = true,
                hapticFeedbackEnabled = true,
            ),
        )
        var localMuted by mutableStateOf(false)
        var cameraStatus by mutableStateOf(WearCameraStatusSnapshot.IDLE)

        composeRule.setContent {
            val realView = LocalView.current
            CompositionLocalProvider(LocalView provides recordingView) {
                ProvideWearAudioFeedback(
                    audioPolicyGate = gate,
                    snapshot = snapshot,
                    localUiAudioMuted = localMuted,
                ) {
                    CompositionLocalProvider(LocalView provides realView) {
                        WearCameraScreen(
                            isConnected = true,
                            cameraStatus = cameraStatus,
                            listState = rememberTransformingLazyColumnState(),
                            isSending = false,
                            feedbackBanner = null,
                            onCapture = {},
                            onBack = {},
                        )
                    }
                }
            }
        }

        val tickHaptic = resolveWearHapticConstant(WearFeedbackCue.COUNTDOWN_TICK)
        val successHaptic = resolveWearHapticConstant(WearFeedbackCue.SUCCESS)
        val errorHaptic = resolveWearHapticConstant(WearFeedbackCue.ERROR)

        // 1. Audio muted + haptics enabled: countdown and outcomes emit zero sound and mapped haptics.
        composeRule.runOnIdle { localMuted = true }
        composeRule.waitForIdle()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.CAMERA_TIMER_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.CAMERA_TIMER_CHIP).performClick()
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(3_500L)
        composeRule.waitForIdle()
        assertEquals(emptyList<Int>(), recordingView.soundEffects)
        assertEquals(
            listOf(HapticFeedbackConstants.CONTEXT_CLICK, tickHaptic, tickHaptic, tickHaptic),
            recordingView.hapticFeedbacks,
        )

        recordingView.clear()
        composeRule.runOnIdle {
            cameraStatus = WearCameraStatusSnapshot(
                state = WearCameraCaptureState.SAVED,
                fileName = "snap_1.jpg",
                updatedAtMs = 1_000L,
            )
        }
        composeRule.waitForIdle()
        assertEquals(emptyList<Int>(), recordingView.soundEffects)
        assertEquals(listOf(successHaptic), recordingView.hapticFeedbacks)

        // 2. DND + haptics disabled: countdown, SUCCESS, and ERROR stay completely silent with no vibration.
        recordingView.clear()
        composeRule.runOnIdle {
            localMuted = false
            snapshot = snapshot.copy(hapticFeedbackEnabled = false)
            cameraStatus = WearCameraStatusSnapshot.IDLE
        }
        osState = osState.copy(interruptionFilter = NotificationManager.INTERRUPTION_FILTER_NONE)
        gate.refreshAsync()
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag(WearCompanionTestTags.CAMERA_TIMER_CHIP))
        composeRule.onNodeWithTag(WearCompanionTestTags.CAMERA_TIMER_CHIP).performClick()
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(3_500L)
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            cameraStatus = WearCameraStatusSnapshot(
                state = WearCameraCaptureState.SAVED,
                fileName = "snap_2.jpg",
                updatedAtMs = 2_000L,
            )
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            cameraStatus = WearCameraStatusSnapshot(
                state = WearCameraCaptureState.ERROR,
                errorMessage = "Viewport inactive",
                updatedAtMs = 3_000L,
            )
        }
        composeRule.waitForIdle()
        assertEquals(emptyList<Int>(), recordingView.soundEffects)
        assertEquals(emptyList<Int>(), recordingView.hapticFeedbacks)

        // 3. uiSoundsEnabled = false, voiceActive = true, and silent ringer suppress audio on camera outcomes.
        osState = osState.copy(interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL)
        gate.refreshAsync()
        composeRule.runOnIdle {
            snapshot = snapshot.copy(uiSoundsEnabled = false, hapticFeedbackEnabled = true)
            cameraStatus = WearCameraStatusSnapshot(
                state = WearCameraCaptureState.SAVED,
                fileName = "snap_3.jpg",
                updatedAtMs = 4_000L,
            )
        }
        composeRule.waitForIdle()
        assertEquals(emptyList<Int>(), recordingView.soundEffects)
        assertEquals(listOf(successHaptic), recordingView.hapticFeedbacks)

        recordingView.clear()
        composeRule.runOnIdle {
            snapshot = snapshot.copy(uiSoundsEnabled = true, voiceActive = true)
            cameraStatus = WearCameraStatusSnapshot(
                state = WearCameraCaptureState.ERROR,
                errorMessage = "Busy",
                updatedAtMs = 5_000L,
            )
        }
        composeRule.waitForIdle()
        assertEquals(emptyList<Int>(), recordingView.soundEffects)
        assertEquals(listOf(errorHaptic), recordingView.hapticFeedbacks)

        recordingView.clear()
        osState = osState.copy(ringerMode = AudioManager.RINGER_MODE_SILENT)
        gate.refreshAsync()
        composeRule.runOnIdle {
            snapshot = snapshot.copy(voiceActive = false)
            cameraStatus = WearCameraStatusSnapshot(
                state = WearCameraCaptureState.SAVED,
                fileName = "snap_4.jpg",
                updatedAtMs = 6_000L,
            )
        }
        composeRule.waitForIdle()
        assertEquals(emptyList<Int>(), recordingView.soundEffects)
        assertEquals(listOf(successHaptic), recordingView.hapticFeedbacks)

        // 4. All policy inputs enabled: camera outcome emits both click audio and haptic.
        recordingView.clear()
        osState = osState.copy(ringerMode = AudioManager.RINGER_MODE_NORMAL)
        gate.refreshAsync()
        composeRule.runOnIdle {
            cameraStatus = WearCameraStatusSnapshot(
                state = WearCameraCaptureState.ERROR,
                errorMessage = "Retry",
                updatedAtMs = 7_000L,
            )
        }
        composeRule.waitForIdle()
        assertEquals(listOf(SoundEffectConstants.CLICK), recordingView.soundEffects)
        assertEquals(listOf(errorHaptic), recordingView.hapticFeedbacks)

        gate.stopObserving()
    }

    @Test
    fun unhostedWearFeedbackLocalsFailClosedWithoutSoundOrHaptics() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val recordingView = RecordingFeedbackView(context)
        var uiAudioCallback: ((WearUiAudioCue) -> Unit)? = null
        var semanticCallback: ((WearFeedbackCue) -> Unit)? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalView provides recordingView) {
                uiAudioCallback = rememberWearUiAudioFeedback()
                semanticCallback = rememberWearFeedback()
            }
        }
        composeRule.waitForIdle()

        WearUiAudioCue.entries.forEach { cue ->
            uiAudioCallback?.invoke(cue)
        }
        WearFeedbackCue.entries.forEach { cue ->
            semanticCallback?.invoke(cue)
        }

        assertEquals(emptyList<Int>(), recordingView.soundEffects)
        assertEquals(emptyList<Int>(), recordingView.hapticFeedbacks)
    }

    private class RecordingFeedbackView(context: Context) : View(context) {
        val soundEffects = mutableListOf<Int>()
        val hapticFeedbacks = mutableListOf<Int>()

        override fun playSoundEffect(soundConstant: Int) {
            soundEffects += soundConstant
        }

        override fun performHapticFeedback(feedbackConstant: Int): Boolean {
            hapticFeedbacks += feedbackConstant
            return true
        }

        fun clear() {
            soundEffects.clear()
            hapticFeedbacks.clear()
        }
    }
}
