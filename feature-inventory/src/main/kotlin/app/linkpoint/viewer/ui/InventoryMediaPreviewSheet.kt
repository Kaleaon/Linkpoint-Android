package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.KeyframeAnim
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.InventorySoundPreviewPlayResult
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleAutoDismissEffect
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ScopedSoundPreviewEffect
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

enum class InventoryMediaPreviewKind {
    SOUND,
    ANIMATION,
}

sealed interface SoundAssetLoadState {
    data object Loading : SoundAssetLoadState

    data class Ready(val durationMs: Long) : SoundAssetLoadState

    data class Failed(val message: String?) : SoundAssetLoadState
}

sealed interface AnimAssetLoadState {
    data object Loading : AnimAssetLoadState

    data class Ready(val anim: KeyframeAnim) : AnimAssetLoadState

    data class Failed(val message: String?) : AnimAssetLoadState
}

data class LocalAnimTransportUiState(
    val active: Boolean = false,
    val paused: Boolean = false,
    val elapsedSec: Float = 0f,
    val durationSec: Float = 0f,
    val loopEnabled: Boolean = false,
    val playbackRate: Float = 1.0f,
    val controlsEnabled: Boolean = false,
)

val ANIM_PREVIEW_SPEED_STEPS: List<Float> = listOf(0.25f, 0.5f, 1.0f, 1.5f, 2.0f)

fun formatAnimationSeconds(
    seconds: Float,
    secondsTemplate: String = "%1\$ss",
    locale: Locale = LocaleFormatters.defaultLocale(),
): String = if (seconds.isFinite() && seconds >= 0f) {
    LocaleFormatters.formatDurationSeconds(
        seconds = seconds,
        decimals = 1,
        template = secondsTemplate,
        locale = locale,
    )
} else {
    "—"
}

fun formatAnimationSpeedLabel(
    rate: Float,
    multiplierTemplate: String = "%1\$s×",
    locale: Locale = LocaleFormatters.defaultLocale(),
): String {
    val formattedRate = LocaleFormatters.formatTrimmedDecimal(
        value = rate.toDouble(),
        maxDecimals = 2,
        locale = locale,
    )
    return LocaleFormatters.isolateLtr(
        LocaleFormatters.format(multiplierTemplate, formattedRate, locale = locale),
        locale = locale,
    )
}

fun animationSpeedTestTag(rate: Float): String {
    val token = when (rate) {
        0.25f -> "0_25x"
        0.5f -> "0_5x"
        1.0f -> "1_0x"
        1.5f -> "1_5x"
        2.0f -> "2_0x"
        else -> "${rate.toString().replace('.', '_')}x"
    }
    return "inventory_preview_anim_speed_$token"
}

enum class PreviewPlaybackNotice {
    NONE,
    LOCAL_SOUND,
    WORLD_SOUND,
    LOCAL_ANIMATION,
    PAUSED_LOCAL_ANIMATION,
    WORLD_ANIMATION,
    SOUND_MUTED,
    DISCONNECTED,
    VOICE_OR_CALL_ACTIVE,
    SYSTEM_POLICY_BLOCKED,
    AUDIO_FOCUS_DENIED,
    ASSET_UNAVAILABLE,
    PLAYBACK_FAILED,
}

const val WORLD_SOUND_NOTICE_FALLBACK_MS: Long = 2_000L
const val WORLD_SOUND_NOTICE_MIN_MS: Long = 1_500L
const val WORLD_SOUND_NOTICE_MAX_MS: Long = 10_000L

fun worldSoundNoticeDurationMs(durationMs: Long): Long = if (durationMs > 0L) {
    durationMs.coerceIn(WORLD_SOUND_NOTICE_MIN_MS, WORLD_SOUND_NOTICE_MAX_MS)
} else {
    WORLD_SOUND_NOTICE_FALLBACK_MS
}

@Composable
fun WorldSoundNoticeAutoClearEffect(
    kind: InventoryMediaPreviewKind,
    assetId: UUID?,
    triggerNonce: Int,
    durationMs: Long,
    onExpire: () -> Unit,
) {
    AccessibleAutoDismissEffect(
        key = Triple(kind, assetId, triggerNonce),
        active = kind == InventoryMediaPreviewKind.SOUND && triggerNonce > 0,
        baseTimeoutMs = worldSoundNoticeDurationMs(durationMs),
        containsIcons = false,
        containsText = true,
        containsControls = false,
        onDismiss = onExpire,
    )
}

fun InventorySoundPreviewPlayResult.toPlaybackNotice(): PreviewPlaybackNotice = when (this) {
    InventorySoundPreviewPlayResult.STARTED -> PreviewPlaybackNotice.NONE

    InventorySoundPreviewPlayResult.MUTED -> PreviewPlaybackNotice.SOUND_MUTED

    InventorySoundPreviewPlayResult.VOICE_OR_CALL_ACTIVE -> PreviewPlaybackNotice.VOICE_OR_CALL_ACTIVE

    InventorySoundPreviewPlayResult.SYSTEM_POLICY_BLOCKED -> PreviewPlaybackNotice.SYSTEM_POLICY_BLOCKED

    InventorySoundPreviewPlayResult.AUDIO_FOCUS_DENIED -> PreviewPlaybackNotice.AUDIO_FOCUS_DENIED

    InventorySoundPreviewPlayResult.ASSET_UNAVAILABLE -> PreviewPlaybackNotice.ASSET_UNAVAILABLE

    InventorySoundPreviewPlayResult.APP_BACKGROUNDED,
    InventorySoundPreviewPlayResult.PLAYBACK_FAILED,
    -> PreviewPlaybackNotice.PLAYBACK_FAILED
}

private fun PreviewPlaybackNotice.isWarning(): Boolean = when (this) {
    PreviewPlaybackNotice.SOUND_MUTED,
    PreviewPlaybackNotice.DISCONNECTED,
    PreviewPlaybackNotice.VOICE_OR_CALL_ACTIVE,
    PreviewPlaybackNotice.SYSTEM_POLICY_BLOCKED,
    PreviewPlaybackNotice.AUDIO_FOCUS_DENIED,
    PreviewPlaybackNotice.ASSET_UNAVAILABLE,
    PreviewPlaybackNotice.PLAYBACK_FAILED,
    -> true

    PreviewPlaybackNotice.NONE,
    PreviewPlaybackNotice.LOCAL_SOUND,
    PreviewPlaybackNotice.WORLD_SOUND,
    PreviewPlaybackNotice.LOCAL_ANIMATION,
    PreviewPlaybackNotice.PAUSED_LOCAL_ANIMATION,
    PreviewPlaybackNotice.WORLD_ANIMATION,
    -> false
}

/**
 * Dedicated themed preview bottom sheet for inventory sounds and animations.
 * Supports local-only playback (zero simulator packets), in-world playback, clean stop/teardown
 * on dismiss/region change/disconnect, and direct AO assignment for animations.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryMediaPreviewSheet(
    item: InventoryItem,
    inv: InventoryState,
    host: ViewerHost,
    onDismiss: () -> Unit,
    onOpenMoreActions: (InventoryItem) -> Unit,
    onAddAnimationToAo: (InventoryItem) -> Unit,
    selfAvatarIdOverride: UUID? = null,
) {
    val context = LocalContext.current
    val resolved = remember(inv, item) { inv.resolveItem(item) }
    val kind = remember(inv, resolved) {
        if (inv.effectiveAssetType(resolved) == InventoryActionLogic.ASSET_SOUND) {
            InventoryMediaPreviewKind.SOUND
        } else {
            InventoryMediaPreviewKind.ANIMATION
        }
    }
    val assetId: UUID? = resolved.assetId?.takeIf { it != Messages.NULL_UUID }
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val localPreviewSoundId by host.inventorySoundPreviewContract.playingSoundId.collectAsStateWithLifecycle()
    val localPreviewFailureSoundId by host.inventorySoundPreviewContract.playbackFailureSoundId.collectAsStateWithLifecycle()

    var soundLoadState by remember(assetId, kind) {
        mutableStateOf<SoundAssetLoadState>(
            if (kind == InventoryMediaPreviewKind.SOUND) {
                val cached = assetId?.let { host.sounds.peek(it) }
                if (cached != null) SoundAssetLoadState.Ready(cached.info.durationMs) else SoundAssetLoadState.Loading
            } else {
                SoundAssetLoadState.Ready(0L)
            },
        )
    }
    var animLoadState by remember(assetId, kind) {
        mutableStateOf<AnimAssetLoadState>(
            if (kind == InventoryMediaPreviewKind.ANIMATION) {
                val cached = assetId?.let { host.animations.peek(it) }
                if (cached != null) AnimAssetLoadState.Ready(cached) else AnimAssetLoadState.Loading
            } else {
                AnimAssetLoadState.Loading
            },
        )
    }
    var soundRetryNonce by remember(assetId) { mutableIntStateOf(0) }
    var animRetryNonce by remember(assetId) { mutableIntStateOf(0) }
    var worldSoundTriggerNonce by remember(assetId) { mutableIntStateOf(0) }
    var activeLocalAnimAvatarId by remember(assetId) { mutableStateOf<UUID?>(null) }
    var activeWorldAnimId by remember(assetId) { mutableStateOf<UUID?>(null) }
    var transientNotice by remember(assetId) { mutableStateOf(PreviewPlaybackNotice.NONE) }
    var localPaused by remember(assetId) { mutableStateOf(false) }
    var localScrubTimeSec by remember(assetId) { mutableStateOf<Float?>(null) }
    var localPlaybackRate by remember(assetId) { mutableFloatStateOf(1.0f) }
    var localLoopOverride by remember(assetId) { mutableStateOf<Boolean?>(null) }
    var displayTimeSec by remember(assetId) { mutableFloatStateOf(0f) }
    var scrubTickNonce by remember(assetId) { mutableIntStateOf(0) }

    fun resetLocalAnimTransport() {
        localPaused = false
        localScrubTimeSec = null
        localPlaybackRate = 1.0f
        localLoopOverride = null
        displayTimeSec = 0f
    }

    fun stopAllPreviews(sendWorldAnimStop: Boolean) {
        if (kind == InventoryMediaPreviewKind.SOUND) {
            host.inventorySoundPreviewContract.stop()
        } else {
            val localAvatarId = activeLocalAnimAvatarId
            if (localAvatarId != null) {
                host.session.scene.clearLocalPreviewAnimation(localAvatarId)
                activeLocalAnimAvatarId = null
            }
            val worldAnim = activeWorldAnimId
            if (worldAnim != null) {
                if (sendWorldAnimStop) {
                    host.session.sendAnimations(listOf(worldAnim to false))
                }
                activeWorldAnimId = null
            }
            resetLocalAnimTransport()
        }
        transientNotice = PreviewPlaybackNotice.NONE
    }

    // Fetch sound Ogg Vorbis asset & duration metadata on open and on explicit Retry.
    LaunchedEffect(kind, assetId, soundRetryNonce) {
        if (kind != InventoryMediaPreviewKind.SOUND) return@LaunchedEffect
        val validSoundId = assetId
        if (validSoundId == null) {
            soundLoadState = SoundAssetLoadState.Failed(null)
            return@LaunchedEffect
        }
        val forceRetry = soundRetryNonce > 0
        if (!forceRetry) {
            host.sounds.peek(validSoundId)?.let { cached ->
                soundLoadState = SoundAssetLoadState.Ready(cached.info.durationMs)
                return@LaunchedEffect
            }
        }
        soundLoadState = SoundAssetLoadState.Loading
        val result = host.sounds.fetch(validSoundId, forceRetry = forceRetry)
        soundLoadState = result.fold(
            onSuccess = { SoundAssetLoadState.Ready(it.info.durationMs) },
            onFailure = { err ->
                if (err is CancellationException) throw err
                SoundAssetLoadState.Failed(
                    err.toUserFacingError(
                        context = context,
                        fallbackResId = FeatureInventoryR.string.inventory_preview_status_load_failed,
                        logTag = "InventoryMediaPreviewSheet",
                    ),
                )
            },
        )
    }

    // Fetch .anim asset & decoded KeyframeAnim metadata on open and on explicit Retry.
    LaunchedEffect(kind, assetId, animRetryNonce) {
        if (kind != InventoryMediaPreviewKind.ANIMATION) return@LaunchedEffect
        val validAnimId = assetId
        if (validAnimId == null) {
            animLoadState = AnimAssetLoadState.Failed(null)
            return@LaunchedEffect
        }
        val forceRetry = animRetryNonce > 0
        if (!forceRetry) {
            host.animations.peek(validAnimId)?.let { cached ->
                animLoadState = AnimAssetLoadState.Ready(cached)
                return@LaunchedEffect
            }
        }
        animLoadState = AnimAssetLoadState.Loading
        val deferred = host.animations.request(validAnimId, forceRetry = forceRetry)
        if (deferred == null) {
            animLoadState = AnimAssetLoadState.Failed(null)
            return@LaunchedEffect
        }
        val result = try {
            deferred.await()
        } catch (err: CancellationException) {
            throw err
        } catch (err: Throwable) {
            Result.failure(err)
        }
        animLoadState = result.fold(
            onSuccess = { AnimAssetLoadState.Ready(it) },
            onFailure = { err ->
                if (err is CancellationException) throw err
                AnimAssetLoadState.Failed(
                    err.toUserFacingError(
                        context = context,
                        fallbackResId = FeatureInventoryR.string.inventory_preview_status_load_failed_anim,
                        logTag = "InventoryMediaPreviewSheet",
                    ),
                )
            },
        )
    }

    val decodedAnim: KeyframeAnim? = (animLoadState as? AnimAssetLoadState.Ready)?.anim
    val animDurationSec = decodedAnim?.safeDuration() ?: 0f
    val effectiveLoop = localLoopOverride ?: decodedAnim?.loop ?: false

    // Advance the UI scrubber readout while local animation preview is actively playing.
    LaunchedEffect(
        kind,
        activeLocalAnimAvatarId,
        localPaused,
        localScrubTimeSec,
        localPlaybackRate,
        effectiveLoop,
        animDurationSec,
        scrubTickNonce,
    ) {
        if (kind != InventoryMediaPreviewKind.ANIMATION) return@LaunchedEffect
        if (activeLocalAnimAvatarId == null || localPaused || localScrubTimeSec != null || animDurationSec <= 0f) {
            return@LaunchedEffect
        }
        var lastNanos = System.nanoTime()
        while (true) {
            delay(50L)
            val nowNanos = System.nanoTime()
            val dtSec = ((nowNanos - lastNanos).coerceAtLeast(0L) / 1_000_000_000f) * localPlaybackRate
            lastNanos = nowNanos
            val anim = decodedAnim
            val next = if (anim != null) {
                anim.sampleTime(
                    elapsedSec = displayTimeSec + dtSec,
                    stopSampleTimeSec = null,
                    sinceStopSec = 0f,
                    loopOverride = localLoopOverride,
                )
            } else {
                (displayTimeSec + dtSec).coerceIn(0f, animDurationSec)
            }
            displayTimeSec = next
            if (!effectiveLoop && next >= animDurationSec) {
                break
            }
        }
    }

    // Stop active previews on region change.
    LaunchedEffect(host.session, kind, assetId) {
        var seenFirst = false
        host.session.region
            .map { it?.handle }
            .distinctUntilChanged()
            .collect {
                if (seenFirst) {
                    stopAllPreviews(sendWorldAnimStop = host.session.state.value == ConnectionState.CONNECTED)
                } else {
                    seenFirst = true
                }
            }
    }

    // Stop active previews on disconnect.
    LaunchedEffect(connectionState) {
        if (connectionState != ConnectionState.CONNECTED) {
            stopAllPreviews(sendWorldAnimStop = false)
        }
    }

    // Auto-clear one-shot in-world sound notice after the bounded clip duration; re-tapping resets the timer.
    WorldSoundNoticeAutoClearEffect(
        kind = kind,
        assetId = assetId,
        triggerNonce = worldSoundTriggerNonce,
        durationMs = (soundLoadState as? SoundAssetLoadState.Ready)?.durationMs ?: 0L,
        onExpire = {
            if (transientNotice == PreviewPlaybackNotice.WORLD_SOUND) {
                transientNotice = PreviewPlaybackNotice.NONE
            }
        },
    )

    // Stop sound previews on lifecycle pause, asset switch, or sheet disposal via shared helper.
    if (kind == InventoryMediaPreviewKind.SOUND) {
        key(assetId) {
            ScopedSoundPreviewEffect(previewController = host.inventorySoundPreviewContract)
        }
    }

    // Clear active animation previews when the sheet leaves composition (dismiss, back press, navigation).
    DisposableEffect(host.session, kind, assetId) {
        onDispose {
            if (kind == InventoryMediaPreviewKind.ANIMATION) {
                stopAllPreviews(sendWorldAnimStop = host.session.state.value == ConnectionState.CONNECTED)
            }
        }
    }

    val effectiveNotice = when {
        kind == InventoryMediaPreviewKind.SOUND && assetId != null && localPreviewSoundId == assetId ->
            PreviewPlaybackNotice.LOCAL_SOUND

        kind == InventoryMediaPreviewKind.SOUND && assetId != null && localPreviewFailureSoundId == assetId ->
            PreviewPlaybackNotice.PLAYBACK_FAILED

        kind == InventoryMediaPreviewKind.ANIMATION && activeLocalAnimAvatarId != null && localPaused ->
            PreviewPlaybackNotice.PAUSED_LOCAL_ANIMATION

        kind == InventoryMediaPreviewKind.ANIMATION && activeLocalAnimAvatarId != null ->
            PreviewPlaybackNotice.LOCAL_ANIMATION

        kind == InventoryMediaPreviewKind.ANIMATION && activeWorldAnimId != null ->
            PreviewPlaybackNotice.WORLD_ANIMATION

        else -> transientNotice
    }

    val canStop = when (kind) {
        InventoryMediaPreviewKind.SOUND -> assetId != null && localPreviewSoundId == assetId
        InventoryMediaPreviewKind.ANIMATION -> activeLocalAnimAvatarId != null || activeWorldAnimId != null
    }

    val isConnected = connectionState == ConnectionState.CONNECTED
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetPaneTitle = stringResource(
        if (kind == InventoryMediaPreviewKind.SOUND) {
            FeatureInventoryR.string.inventory_preview_sound_sheet_title
        } else {
            FeatureInventoryR.string.inventory_preview_animation_sheet_title
        },
    )

    val metadataSubtitle = remember(inv, resolved, kind, soundLoadState, animLoadState, context) {
        val secondsTemplate = context.getString(FeatureInventoryR.string.world_gesture_editor_wait_seconds_template)
        val formattedAnimDuration = if (kind == InventoryMediaPreviewKind.ANIMATION && animDurationSec > 0f) {
            formatAnimationSeconds(animDurationSec, secondsTemplate = secondsTemplate)
        } else {
            null
        }
        buildPreviewMetadataSubtitle(
            typeLabel = InventoryActionLogic.assetTypeLabel(inv, resolved, context),
            permissionSummary = if (resolved.isLink) null else resolved.permissionSummary(),
            durationMs = (soundLoadState as? SoundAssetLoadState.Ready)?.durationMs?.takeIf {
                kind == InventoryMediaPreviewKind.SOUND && it > 0L
            },
            formattedDuration = formattedAnimDuration,
        )
    }

    val localTransportState = LocalAnimTransportUiState(
        active = activeLocalAnimAvatarId != null,
        paused = localPaused,
        elapsedSec = displayTimeSec.coerceIn(0f, animDurationSec.coerceAtLeast(0f)),
        durationSec = animDurationSec,
        loopEnabled = effectiveLoop,
        playbackRate = localPlaybackRate,
        controlsEnabled = kind == InventoryMediaPreviewKind.ANIMATION &&
            activeLocalAnimAvatarId != null &&
            activeWorldAnimId == null,
    )

    ThemedBottomSheet(
        onDismissRequest = {
            stopAllPreviews(sendWorldAnimStop = isConnected)
            onDismiss()
        },
        sheetState = sheetState,
        paneTitleText = sheetPaneTitle,
        scrollableBody = true,
        modifier = Modifier.testTag("inventory_media_preview_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        InventoryMediaPreviewSheetContent(
            title = item.name,
            subtitle = metadataSubtitle,
            kind = kind,
            soundLoadState = soundLoadState,
            animLoadState = animLoadState,
            animTransport = localTransportState,
            playbackNotice = effectiveNotice,
            canPlayLocally = when (kind) {
                InventoryMediaPreviewKind.SOUND -> soundLoadState is SoundAssetLoadState.Ready && assetId != null
                InventoryMediaPreviewKind.ANIMATION -> assetId != null
            },
            canPlayInWorld = assetId != null,
            canStop = canStop,
            onPlayLocally = {
                val validAssetId = assetId ?: return@InventoryMediaPreviewSheetContent
                if (kind == InventoryMediaPreviewKind.SOUND) {
                    transientNotice = host.inventorySoundPreviewContract.playWithResult(validAssetId).toPlaybackNotice()
                } else {
                    val targetAvatarId = selfAvatarIdOverride ?: host.session.selfId
                    if (targetAvatarId == null) {
                        transientNotice = PreviewPlaybackNotice.DISCONNECTED
                    } else {
                        val prevWorld = activeWorldAnimId
                        if (prevWorld != null) {
                            host.session.sendAnimations(listOf(prevWorld to false))
                            activeWorldAnimId = null
                        }
                        resetLocalAnimTransport()
                        val _ = host.animations.request(validAssetId)
                        host.session.scene.setLocalPreviewAnimation(targetAvatarId, validAssetId)
                        activeLocalAnimAvatarId = targetAvatarId
                        transientNotice = PreviewPlaybackNotice.LOCAL_ANIMATION
                    }
                }
            },
            onPlayInWorld = {
                val validAssetId = assetId ?: return@InventoryMediaPreviewSheetContent
                if (!isConnected) {
                    transientNotice = PreviewPlaybackNotice.DISCONNECTED
                } else if (kind == InventoryMediaPreviewKind.SOUND) {
                    host.inventorySoundPreviewContract.stop()
                    if (host.session.playSoundInWorld(validAssetId)) {
                        transientNotice = PreviewPlaybackNotice.WORLD_SOUND
                        worldSoundTriggerNonce++
                    } else {
                        transientNotice = PreviewPlaybackNotice.DISCONNECTED
                    }
                } else {
                    val localAvatarId = activeLocalAnimAvatarId
                    if (localAvatarId != null) {
                        host.session.scene.clearLocalPreviewAnimation(localAvatarId)
                        activeLocalAnimAvatarId = null
                    }
                    resetLocalAnimTransport()
                    val _ = host.animations.request(validAssetId)
                    host.session.sendOneShotAnimation(validAssetId)
                    activeWorldAnimId = validAssetId
                    transientNotice = PreviewPlaybackNotice.WORLD_ANIMATION
                }
            },
            onStop = {
                stopAllPreviews(sendWorldAnimStop = isConnected)
            },
            onRetryLoad = {
                transientNotice = PreviewPlaybackNotice.NONE
                if (kind == InventoryMediaPreviewKind.SOUND) {
                    host.inventorySoundPreviewContract.clearPlaybackFailure()
                    soundRetryNonce++
                } else {
                    animRetryNonce++
                }
            },
            onTogglePlayPause = {
                val localAvatarId = activeLocalAnimAvatarId ?: return@InventoryMediaPreviewSheetContent
                if (activeWorldAnimId != null) return@InventoryMediaPreviewSheetContent
                val nextPaused = !localPaused
                val nextScrub = if (nextPaused) displayTimeSec.coerceIn(0f, animDurationSec.coerceAtLeast(0f)) else null
                localPaused = nextPaused
                localScrubTimeSec = nextScrub
                if (!nextPaused) {
                    scrubTickNonce++
                }
                val _ = host.session.scene.updateLocalPreviewAnimationTransport(
                    avatarId = localAvatarId,
                    paused = nextPaused,
                    scrubTimeSec = nextScrub,
                    playbackRate = localPlaybackRate,
                    loopOverride = localLoopOverride,
                )
            },
            onScrub = { newTimeSec ->
                val localAvatarId = activeLocalAnimAvatarId ?: return@InventoryMediaPreviewSheetContent
                if (activeWorldAnimId != null) return@InventoryMediaPreviewSheetContent
                val clamped = if (animDurationSec > 0f) newTimeSec.coerceIn(0f, animDurationSec) else 0f
                displayTimeSec = clamped
                localScrubTimeSec = clamped
                val _ = host.session.scene.updateLocalPreviewAnimationTransport(
                    avatarId = localAvatarId,
                    paused = localPaused,
                    scrubTimeSec = clamped,
                    playbackRate = localPlaybackRate,
                    loopOverride = localLoopOverride,
                )
            },
            onScrubFinished = {
                val localAvatarId = activeLocalAnimAvatarId ?: return@InventoryMediaPreviewSheetContent
                if (activeWorldAnimId != null) return@InventoryMediaPreviewSheetContent
                if (!localPaused) {
                    localScrubTimeSec = null
                    scrubTickNonce++
                    val _ = host.session.scene.updateLocalPreviewAnimationTransport(
                        avatarId = localAvatarId,
                        paused = false,
                        scrubTimeSec = null,
                        playbackRate = localPlaybackRate,
                        loopOverride = localLoopOverride,
                    )
                }
            },
            onToggleLoopOverride = {
                val localAvatarId = activeLocalAnimAvatarId ?: return@InventoryMediaPreviewSheetContent
                if (activeWorldAnimId != null) return@InventoryMediaPreviewSheetContent
                val nextLoop = !effectiveLoop
                localLoopOverride = nextLoop
                val _ = host.session.scene.updateLocalPreviewAnimationTransport(
                    avatarId = localAvatarId,
                    paused = localPaused,
                    scrubTimeSec = localScrubTimeSec,
                    playbackRate = localPlaybackRate,
                    loopOverride = nextLoop,
                )
            },
            onSelectPlaybackRate = { rate ->
                val localAvatarId = activeLocalAnimAvatarId ?: return@InventoryMediaPreviewSheetContent
                if (activeWorldAnimId != null) return@InventoryMediaPreviewSheetContent
                localPlaybackRate = rate
                val _ = host.session.scene.updateLocalPreviewAnimationTransport(
                    avatarId = localAvatarId,
                    paused = localPaused,
                    scrubTimeSec = localScrubTimeSec,
                    playbackRate = rate,
                    loopOverride = localLoopOverride,
                )
            },
            onAddToAo = if (kind == InventoryMediaPreviewKind.ANIMATION) {
                {
                    stopAllPreviews(sendWorldAnimStop = isConnected)
                    onDismiss()
                    onAddAnimationToAo(resolved)
                }
            } else {
                null
            },
            onMoreActions = {
                stopAllPreviews(sendWorldAnimStop = isConnected)
                onDismiss()
                onOpenMoreActions(item)
            },
        )
    }
}

fun buildPreviewMetadataSubtitle(
    typeLabel: String,
    permissionSummary: String?,
    durationMs: Long?,
    formattedDuration: String? = null,
): String = buildString {
    append(typeLabel)
    if (!permissionSummary.isNullOrBlank()) {
        append(" · ")
        append(permissionSummary)
    }
    if (!formattedDuration.isNullOrBlank()) {
        append(" · ")
        append(formattedDuration)
    } else if (durationMs != null && durationMs > 0L) {
        append(" · ")
        append(InventoryActionLogic.formatAudioDuration(durationMs))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InventoryMediaPreviewSheetContent(
    title: String,
    subtitle: String,
    kind: InventoryMediaPreviewKind,
    soundLoadState: SoundAssetLoadState,
    playbackNotice: PreviewPlaybackNotice,
    canPlayLocally: Boolean,
    canPlayInWorld: Boolean,
    canStop: Boolean,
    onPlayLocally: () -> Unit,
    onPlayInWorld: () -> Unit,
    onStop: () -> Unit,
    onRetryLoad: () -> Unit,
    onAddToAo: (() -> Unit)?,
    onMoreActions: () -> Unit,
    animLoadState: AnimAssetLoadState = AnimAssetLoadState.Loading,
    animTransport: LocalAnimTransportUiState = LocalAnimTransportUiState(),
    onTogglePlayPause: () -> Unit = {},
    onScrub: (Float) -> Unit = {},
    onScrubFinished: () -> Unit = {},
    onToggleLoopOverride: () -> Unit = {},
    onSelectPlaybackRate: (Float) -> Unit = {},
) {
    val playPrimaryInteractionSound = kind != InventoryMediaPreviewKind.SOUND
    val playStopInteractionSound = !(kind == InventoryMediaPreviewKind.SOUND && playbackNotice == PreviewPlaybackNotice.LOCAL_SOUND)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = LocalLinkpointDensity.current.sectionSpacing),
    ) {
        // 1. Header Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (kind == InventoryMediaPreviewKind.SOUND) {
                            LinkpointIcons.Media.VolumeOn
                        } else {
                            LinkpointIcons.Avatar.Animation
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("inventory_preview_title"),
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("inventory_preview_subtitle"),
                )
            }
        }

        // 2. Subtle Horizontal Divider
        ThemedHorizontalDivider(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.sectionSpacing),
            style = ThemedDividerStyle.SUBTLE,
        )

        // 3. Loading / Error / Playback Status Row (fixed minimum height to prevent vertical layout shift)
        val isAssetLoading = (kind == InventoryMediaPreviewKind.SOUND && soundLoadState is SoundAssetLoadState.Loading) ||
            (kind == InventoryMediaPreviewKind.ANIMATION && animLoadState is AnimAssetLoadState.Loading)
        val isAssetFailed = (kind == InventoryMediaPreviewKind.SOUND && soundLoadState is SoundAssetLoadState.Failed) ||
            (kind == InventoryMediaPreviewKind.ANIMATION && animLoadState is AnimAssetLoadState.Failed)
        val showStatusRow = isAssetLoading || isAssetFailed || playbackNotice != PreviewPlaybackNotice.NONE
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding)
                .defaultMinSize(minHeight = 52.dp)
                .testTag("inventory_preview_status_slot"),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (showStatusRow) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    when {
                        isAssetLoading && playbackNotice == PreviewPlaybackNotice.NONE -> {
                            val loadingLabel = stringResource(
                                if (kind == InventoryMediaPreviewKind.SOUND) {
                                    FeatureInventoryR.string.inventory_preview_status_loading_sound
                                } else {
                                    FeatureInventoryR.string.inventory_preview_status_loading_anim
                                },
                            )
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.testTag("inventory_preview_loading"),
                            ) {
                                LinkpointLoadingState(
                                    layout = LinkpointLoadingLayout.Inline,
                                    size = 14.dp,
                                    label = loadingLabel,
                                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    labelStyle = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }

                        isAssetFailed && playbackNotice == PreviewPlaybackNotice.NONE -> {
                            val failedLabel = stringResource(
                                if (kind == InventoryMediaPreviewKind.SOUND) {
                                    FeatureInventoryR.string.inventory_preview_status_load_failed
                                } else {
                                    FeatureInventoryR.string.inventory_preview_status_load_failed_anim
                                },
                            )
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                shape = LocalLinkpointLook.current.tileShape,
                                containerColor = MaterialTheme.colorScheme.themedSubtleContainerTint(ContainerTone.ERROR),
                                borderColor = MaterialTheme.colorScheme.error,
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .linkpointAssertiveAlert(mergeDescendants = true)
                                    .testTag("inventory_preview_error"),
                            ) {
                                Text(
                                    text = failedLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                                )
                            }
                            Spacer(modifier = Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                            ThemedButton(
                                onClick = onRetryLoad,
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("inventory_preview_retry"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                Text(text = stringResource(ViewerResourceBridge.stringResByName("action_retry", "Retry")))
                            }
                        }

                        playbackNotice != PreviewPlaybackNotice.NONE -> {
                            val isWarning = playbackNotice.isWarning()
                            val pillContainer = if (isWarning) {
                                MaterialTheme.colorScheme.themedSubtleContainerTint(ContainerTone.ERROR)
                            } else {
                                MaterialTheme.colorScheme.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.15f)
                            }
                            val pillBorder = if (isWarning) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.themedSubtleContainerTint(ContainerTone.PRIMARY)
                            }
                            val dotColor = if (isWarning) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primaryContainer
                            }
                            val textColor = if (isWarning) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            }
                            val statusText = when (playbackNotice) {
                                PreviewPlaybackNotice.LOCAL_SOUND ->
                                    stringResource(FeatureInventoryR.string.inventory_preview_status_playing_local_sound)

                                PreviewPlaybackNotice.WORLD_SOUND ->
                                    stringResource(FeatureInventoryR.string.inventory_preview_status_playing_world_sound)

                                PreviewPlaybackNotice.LOCAL_ANIMATION ->
                                    stringResource(FeatureInventoryR.string.inventory_preview_status_playing_local_anim)

                                PreviewPlaybackNotice.PAUSED_LOCAL_ANIMATION ->
                                    stringResource(FeatureInventoryR.string.inventory_preview_status_paused_local_anim)

                                PreviewPlaybackNotice.WORLD_ANIMATION ->
                                    stringResource(FeatureInventoryR.string.inventory_preview_status_playing_world_anim)

                                PreviewPlaybackNotice.SOUND_MUTED ->
                                    stringResource(ViewerResourceBridge.stringResByName("inventory_preview_status_sound_muted", "Sound is muted in audio settings"))

                                PreviewPlaybackNotice.DISCONNECTED ->
                                    stringResource(FeatureInventoryR.string.inventory_preview_status_disconnected)

                                PreviewPlaybackNotice.VOICE_OR_CALL_ACTIVE ->
                                    stringResource(ViewerResourceBridge.stringResByName("inventory_preview_status_voice_or_call_active", "Unavailable during an active voice call"))

                                PreviewPlaybackNotice.SYSTEM_POLICY_BLOCKED ->
                                    stringResource(ViewerResourceBridge.stringResByName("inventory_preview_status_system_policy_blocked", "Blocked by Silent or Do Not Disturb mode"))

                                PreviewPlaybackNotice.AUDIO_FOCUS_DENIED ->
                                    stringResource(ViewerResourceBridge.stringResByName("inventory_preview_status_audio_focus_denied", "Another app is using device audio"))

                                PreviewPlaybackNotice.ASSET_UNAVAILABLE ->
                                    stringResource(ViewerResourceBridge.stringResByName("inventory_preview_status_asset_unavailable", "Sound isn\\'t ready to play yet"))

                                PreviewPlaybackNotice.PLAYBACK_FAILED ->
                                    stringResource(ViewerResourceBridge.stringResByName("inventory_preview_status_playback_failed", "Couldn\\'t play sound locally"))

                                PreviewPlaybackNotice.NONE -> ""
                            }
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                shape = LocalLinkpointLook.current.tileShape,
                                containerColor = pillContainer,
                                borderColor = pillBorder,
                                modifier = Modifier
                                    .linkpointPoliteStatus(mergeDescendants = true)
                                    .testTag("inventory_preview_status_pill"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                                            .background(dotColor),
                                    )
                                    Text(
                                        text = statusText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = textColor,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3b. Animation Metadata Grid + Local Playback Transport Card
        if (kind == InventoryMediaPreviewKind.ANIMATION) {
            val readyAnim = (animLoadState as? AnimAssetLoadState.Ready)?.anim
            if (readyAnim != null) {
                AnimationMetadataCard(
                    anim = readyAnim,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                        .padding(bottom = LocalLinkpointDensity.current.cardPadding),
                )
            }
            AnimationLocalTransportCard(
                transport = animTransport,
                onTogglePlayPause = onTogglePlayPause,
                onScrub = onScrub,
                onScrubFinished = onScrubFinished,
                onToggleLoopOverride = onToggleLoopOverride,
                onSelectPlaybackRate = onSelectPlaybackRate,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                    .padding(bottom = LocalLinkpointDensity.current.cardPadding),
            )
        }

        // 4. Primary Control Row: Adaptive two-button bar (stacks cleanly at compact/2x)
        AdaptiveCardActionBar(
            actions = listOf(
                AdaptiveCardButtonAction(
                    label = stringResource(FeatureInventoryR.string.inventory_preview_play_locally),
                    onClick = onPlayLocally,
                    enabled = canPlayLocally,
                    variant = ThemedButtonVariant.PRIMARY,
                    icon = LinkpointIcons.Media.Headphones,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.cardPadding),
                    playInteractionSound = playPrimaryInteractionSound,
                    testTag = "inventory_preview_play_local",
                ),
                AdaptiveCardButtonAction(
                    label = stringResource(FeatureInventoryR.string.inventory_preview_play_in_world),
                    onClick = onPlayInWorld,
                    enabled = canPlayInWorld,
                    variant = ThemedButtonVariant.OUTLINED,
                    icon = LinkpointIcons.World.PublicGlobe,
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.cardPadding),
                    playInteractionSound = playPrimaryInteractionSound,
                    testTag = "inventory_preview_play_world",
                ),
            ),
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.sectionSpacing),
            strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        )

        // 5. Full-width 48dp Subtle Error-Tinted Tonal "Stop" Button
        ThemedButton(
            onClick = onStop,
            variant = ThemedButtonVariant.TONAL,
            enabled = canStop,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.themedSubtleContainerTint(ContainerTone.ERROR),
                contentColor = MaterialTheme.colorScheme.error,
            ),
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding),
            playInteractionSound = playStopInteractionSound,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                .padding(top = LocalLinkpointDensity.current.cardPadding)
                .defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_preview_stop"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Media.Stop,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("inventory_preview_stop", "Stop")),
                style = MaterialTheme.typography.labelLarge,
            )
        }

        // 6. Optional Animation AO assignment row
        if (onAddToAo != null) {
            ThemedHorizontalDivider(
                modifier = Modifier
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                    .padding(top = LocalLinkpointDensity.current.sectionSpacing),
                style = ThemedDividerStyle.SUBTLE,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .themedAudioClickable(drawBorder = false, role = Role.Button, onClick = onAddToAo)
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding)
                    .testTag("inventory_preview_add_to_ao"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.compactSpacing),
            ) {
                Text(
                    text = stringResource(FeatureInventoryR.string.social_info_add_to_client_side_ao),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = LinkpointIcons.Avatar.Animation,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 7. Divider + Compact "More actions" Secondary List Row
        ThemedHorizontalDivider(
            modifier = Modifier
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                .padding(top = if (onAddToAo != null) 0.dp else LocalLinkpointDensity.current.sectionSpacing),
            style = ThemedDividerStyle.SUBTLE,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .themedAudioClickable(drawBorder = false, role = Role.Button, onClick = onMoreActions)
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding)
                .testTag("inventory_preview_more_actions"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.compactSpacing),
        ) {
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("inventory_preview_more_actions", "More actions")),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = LinkpointIcons.Action.MoreVertical,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AnimationMetadataCard(
    anim: KeyframeAnim,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointDensity.current
    val secondsTemplate = stringResource(FeatureInventoryR.string.world_gesture_editor_wait_seconds_template)
    val safeDur = anim.safeDuration()
    val durationText = if (safeDur > 0f) formatAnimationSeconds(safeDur, secondsTemplate = secondsTemplate) else "—"
    val loopText = if (anim.loop) {
        if (safeDur > 0f) {
            val inPt = if (anim.loopInPoint.isFinite()) anim.loopInPoint.coerceIn(0f, safeDur) else 0f
            val outPt = if (anim.loopOutPoint.isFinite()) anim.loopOutPoint.coerceIn(inPt, safeDur) else safeDur
            stringResource(
                FeatureInventoryR.string.inventory_preview_anim_loop_yes_range,
                formatAnimationSeconds(inPt, secondsTemplate = secondsTemplate),
                formatAnimationSeconds(outPt, secondsTemplate = secondsTemplate),
            )
        } else {
            stringResource(FeatureInventoryR.string.inventory_preview_anim_loop_yes)
        }
    } else {
        stringResource(FeatureInventoryR.string.inventory_preview_anim_loop_no)
    }
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.testTag("inventory_preview_anim_metadata"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.cardPadding),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.itemSpacing),
            ) {
                AnimationMetadataCell(
                    label = stringResource(FeatureInventoryR.string.inventory_preview_anim_priority),
                    value = anim.basePriority.toString(),
                    valueTag = "inventory_preview_anim_priority",
                    modifier = Modifier.weight(1f),
                )
                AnimationMetadataCell(
                    label = stringResource(FeatureInventoryR.string.inventory_preview_anim_duration),
                    value = durationText,
                    valueTag = "inventory_preview_anim_duration",
                    modifier = Modifier.weight(1f),
                )
                AnimationMetadataCell(
                    label = stringResource(FeatureInventoryR.string.inventory_preview_anim_loop),
                    value = loopText,
                    valueTag = "inventory_preview_anim_loop",
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.itemSpacing),
            ) {
                AnimationMetadataCell(
                    label = stringResource(FeatureInventoryR.string.inventory_preview_anim_ease_in),
                    value = formatAnimationSeconds(anim.easeInDuration, secondsTemplate = secondsTemplate),
                    valueTag = "inventory_preview_anim_ease_in",
                    modifier = Modifier.weight(1f),
                )
                AnimationMetadataCell(
                    label = stringResource(FeatureInventoryR.string.inventory_preview_anim_ease_out),
                    value = formatAnimationSeconds(anim.easeOutDuration, secondsTemplate = secondsTemplate),
                    valueTag = "inventory_preview_anim_ease_out",
                    modifier = Modifier.weight(1f),
                )
                AnimationMetadataCell(
                    label = stringResource(FeatureInventoryR.string.inventory_preview_anim_joints),
                    value = anim.joints.size.toString(),
                    valueTag = "inventory_preview_anim_joints",
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun AnimationMetadataCell(
    label: String,
    value: String,
    valueTag: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.compactSpacing),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(valueTag),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnimationLocalTransportCard(
    transport: LocalAnimTransportUiState,
    onTogglePlayPause: () -> Unit,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    onToggleLoopOverride: () -> Unit,
    onSelectPlaybackRate: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointDensity.current
    val secondsTemplate = stringResource(FeatureInventoryR.string.world_gesture_editor_wait_seconds_template)
    val multiplierTemplate = viewerStringResource("settings_controls_unit_multiplier", "%1\$s×")
    val sliderMax = transport.durationSec.coerceAtLeast(0.01f)
    val sliderValue = transport.elapsedSec.coerceIn(0f, sliderMax)
    val scrubberCd = stringResource(FeatureInventoryR.string.inventory_preview_anim_scrubber_cd)
    val playPauseCd = stringResource(
        if (transport.paused) {
            FeatureInventoryR.string.inventory_preview_anim_play_cd
        } else {
            FeatureInventoryR.string.inventory_preview_anim_pause_cd
        },
    )
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.testTag("inventory_preview_anim_transport"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_preview_anim_scrubber_container"),
                contentAlignment = Alignment.Center,
            ) {
                ThemedSlider(
                    value = sliderValue,
                    onValueChange = onScrub,
                    onValueChangeFinished = onScrubFinished,
                    valueRange = 0f..sliderMax,
                    enabled = transport.controlsEnabled && transport.durationSec > 0f,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = scrubberCd }
                        .testTag("inventory_preview_anim_scrubber"),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.itemSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatAnimationSeconds(transport.elapsedSec, secondsTemplate = secondsTemplate),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("inventory_preview_anim_elapsed"),
                )
                Text(
                    text = if (transport.durationSec > 0f) {
                        formatAnimationSeconds(transport.durationSec, secondsTemplate = secondsTemplate)
                    } else {
                        "—"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("inventory_preview_anim_total"),
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.itemSpacing),
                verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
            ) {
                ThemedButton(
                    onClick = onTogglePlayPause,
                    enabled = transport.controlsEnabled,
                    variant = ThemedButtonVariant.PRIMARY,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                    contentPadding = PaddingValues(horizontal = density.compactSpacing, vertical = density.compactSpacing),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = playPauseCd }
                        .testTag("inventory_preview_anim_play_pause"),
                ) {
                    Icon(
                        imageVector = if (transport.paused) LinkpointIcons.Media.Play else LinkpointIcons.Media.Pause,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                }
                ThemedChip(
                    label = stringResource(FeatureInventoryR.string.inventory_preview_anim_loop),
                    onClick = onToggleLoopOverride,
                    icon = LinkpointIcons.Action.Refresh,
                    selected = transport.loopEnabled,
                    enabled = transport.controlsEnabled,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_preview_anim_loop_toggle"),
                )
                for (rate in ANIM_PREVIEW_SPEED_STEPS) {
                    val speedLabel = formatAnimationSpeedLabel(rate, multiplierTemplate = multiplierTemplate)
                    ThemedChip(
                        label = speedLabel,
                        onClick = { onSelectPlaybackRate(rate) },
                        selected = kotlin.math.abs(transport.playbackRate - rate) < 0.01f,
                        enabled = transport.controlsEnabled,
                        contentDescription = stringResource(FeatureInventoryR.string.inventory_preview_anim_speed_cd, speedLabel),
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag(animationSpeedTestTag(rate)),
                    )
                }
            }
        }
    }
}
